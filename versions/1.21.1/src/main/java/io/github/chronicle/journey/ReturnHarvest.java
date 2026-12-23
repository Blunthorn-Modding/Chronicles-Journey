package io.github.chronicle.journey;

import com.google.gson.Gson;
import com.mojang.serialization.Codec;
import io.github.chronicle.core.areas.AreaBounds;
import io.github.chronicle.core.authoring.AuthoringSite;
import io.github.chronicle.core.authoring.BlockPosition;
import io.github.chronicle.core.persistence.AtomicDataFile;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentTarget;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.minecraft.block.Block;
import net.minecraft.block.Blocks;
import net.minecraft.block.CropBlock;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.world.ChunkTicketType;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.Identifier;
import net.minecraft.util.WorldSavePath;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import org.slf4j.LoggerFactory;

/** Performs one finale harvest. The crop ages and the applied marker live in the same chunk save. */
final class ReturnHarvest {
    private static final Gson JSON = new Gson();
    private static final org.slf4j.Logger LOGGER = LoggerFactory.getLogger("chronicle_journey");
    private static final int MAX_CHUNKS = 96;
    private static final int MAX_PLOT_CELLS = 4096;
    private static final int TICKET_TICKS = 200;
    private static final ChunkTicketType<ChunkPos> TICKET = ChunkTicketType.create("chronicle_journey:return_harvest", java.util.Comparator.comparingLong(ChunkPos::toLong), TICKET_TICKS);
    private static final Map<MinecraftServer, Runtime> RUNTIMES = new IdentityHashMap<>();
    private static AttachmentType<String> marker;

    private ReturnHarvest() {}

    static void register() {
        marker = AttachmentRegistry.createPersistent(Identifier.of("chronicle_journey", "return_harvest"), Codec.STRING);
    }

    static void validate(JourneyConfig config, Map<String, AuthoringSite> sites) {
        var bounds = config.harvestPlots().stream().map(plot -> bounds(config, sites, plot)).toList();
        split(bounds);
    }

    private static AreaBounds bounds(JourneyConfig config, Map<String, AuthoringSite> sites, JourneyConfig.HarvestPlot plot) {
        if (!(sites.get(plot.region()) instanceof AuthoringSite.Region region) || region.revision() != plot.revision()) {
            throw new IllegalArgumentException("Select the current Region for return harvest plot " + plot.region() + ".");
        }
        if (config.destinations().values().stream().noneMatch(dest -> dest.dimension().equals(region.dimension()))) {
            throw new IllegalArgumentException("Return harvest plot " + plot.region() + " must be in a destination world.");
        }
        var bounds = AreaBounds.from(region);
        if (bounds.cells() > MAX_PLOT_CELLS) {
            throw new IllegalArgumentException("Return harvest plot " + plot.region() + " may cover up to 4,096 blocks.");
        }
        return bounds;
    }

    static void load(MinecraftServer server) {
        var file = server.getSavePath(WorldSavePath.ROOT).resolve("chronicle/journey-return-harvest.json");
        var storage = new AtomicDataFile(file, 512 * 1024);
        try {
            byte[] data = storage.load();
            var plan = data == null ? null : JSON.fromJson(new String(data, StandardCharsets.UTF_8), Plan.class);
            if (data != null && plan == null) throw new IOException("Missing saved harvest plan.");
            RUNTIMES.put(server, new Runtime(storage, plan));
        } catch (IOException | RuntimeException failure) {
            LOGGER.error("Unable to read the Journey return harvest. The file was preserved.", failure);
        }
    }

    static void close(MinecraftServer server) {
        var runtime = RUNTIMES.remove(server);
        if (runtime != null) runtime.releaseTicket();
    }

    static void prepare(MinecraftServer server, JourneyConfig config, TransferJournal.Prepared draft) throws IOException {
        var goal = draft.returnVoyage();
        if (goal == null || goal.complete() || draft.leg() == null || !goal.destination().equals(draft.leg().to())
                || draft.visited().contains(goal.destination()) || config.harvestPlots().isEmpty()) return;
        var runtime = RUNTIMES.get(server);
        if (runtime == null) throw new IOException("Return harvest storage is unavailable.");
        if (runtime.plan != null && (runtime.plan.started() || runtime.plan.passage().equals(draft.id()))) return;
        var sites = VesselSites.sites(server);
        var plots = new ArrayList<AreaBounds>();
        for (var plot : config.harvestPlots()) {
            try {
                plots.add(bounds(config, sites, plot));
            } catch (IllegalArgumentException stale) {
                LOGGER.warn(stale.getMessage());
            }
        }
        runtime.save(new Plan(draft.id(), false, split(plots)));
    }

    static void observeArrival(MinecraftServer server, TransferJournal.Prepared passage) throws IOException {
        var runtime = RUNTIMES.get(server);
        if (runtime == null || runtime.plan == null || runtime.plan.started() || passage == null
                || passage.stage() != TransferJournal.Stage.COMPLETE || !runtime.plan.passage().equals(passage.id())) return;
        runtime.save(new Plan(runtime.plan.passage(), true, runtime.plan.remaining()));
    }

    static void tick(MinecraftServer server, TransferJournal journal) {
        var runtime = RUNTIMES.get(server);
        if (journal == null || runtime == null || runtime.plan == null || server.getTicks() < runtime.nextAttempt) return;
        runtime.nextAttempt = server.getTicks() + 10;
        try {
            observeArrival(server, journal.current());
            if (runtime.plan.started() && !runtime.plan.remaining().isEmpty()) runtime.apply(server);
        } catch (IOException | IllegalArgumentException | IllegalStateException failure) {
            runtime.nextAttempt = server.getTicks() + 200;
            LOGGER.warn("Journey could not finish the return harvest. The remaining plots will be retried.", failure);
        }
    }

    private static List<ChunkWork> split(List<AreaBounds> plots) {
        var groups = new LinkedHashMap<Chunk, List<AreaBounds>>();
        for (var plot : plots) {
            for (int x = plot.min().x() >> 4; x <= plot.max().x() >> 4; x++) {
                for (int z = plot.min().z() >> 4; z <= plot.max().z() >> 4; z++) {
                    var min = new BlockPosition(Math.max(plot.min().x(), x << 4), plot.min().y(), Math.max(plot.min().z(), z << 4));
                    var max = new BlockPosition(Math.min(plot.max().x(), (x << 4) + 15), plot.max().y(), Math.min(plot.max().z(), (z << 4) + 15));
                    var key = new Chunk(plot.dimension(), x, z);
                    groups.computeIfAbsent(key, ignored -> new ArrayList<>())
                            .add(new AreaBounds(plot.regionId(), plot.dimension(), plot.regionRevision(), min, max));
                    if (groups.size() > MAX_CHUNKS) throw new IllegalArgumentException("Return harvest plots may span up to 96 chunks.");
                }
            }
        }
        return groups.entrySet().stream().map(entry -> new ChunkWork(entry.getKey(), entry.getValue())).toList();
    }

    private static void mature(ServerWorld world, AreaBounds plot) {
        var mutable = new BlockPos.Mutable();
        for (int y = plot.min().y(); y <= plot.max().y(); y++) {
            for (int z = plot.min().z(); z <= plot.max().z(); z++) {
                for (int x = plot.min().x(); x <= plot.max().x(); x++) {
                    var position = mutable.set(x, y, z);
                    var state = world.getBlockState(position);
                    if (state.isOf(Blocks.WHEAT) || state.isOf(Blocks.CARROTS) || state.isOf(Blocks.POTATOES) || state.isOf(Blocks.BEETROOTS)) {
                        var crop = (CropBlock) state.getBlock();
                        if (!crop.isMature(state) && world.getBlockState(position.down()).isOf(Blocks.FARMLAND)) {
                            world.setBlockState(position, crop.withAge(crop.getMaxAge()), Block.NOTIFY_LISTENERS);
                        }
                    }
                }
            }
        }
    }

    private record Chunk(String dimension, int x, int z) {}

    private record ChunkWork(Chunk chunk, List<AreaBounds> plots) {
        ChunkWork {
            Objects.requireNonNull(chunk);
            plots = List.copyOf(plots);
            if (plots.isEmpty() || plots.size() > JourneyConfig.MAX_HARVEST_PLOTS
                    || plots.stream().anyMatch(plot -> !chunk.dimension().equals(plot.dimension())
                    || (plot.min().x() >> 4) != chunk.x() || (plot.max().x() >> 4) != chunk.x()
                    || (plot.min().z() >> 4) != chunk.z() || (plot.max().z() >> 4) != chunk.z()
                    || plot.cells() > MAX_PLOT_CELLS)) throw new IllegalArgumentException("Invalid return harvest chunk.");
        }
    }

    private record Plan(UUID passage, boolean started, List<ChunkWork> remaining) {
        Plan {
            Objects.requireNonNull(passage);
            remaining = List.copyOf(remaining);
            if (remaining.size() > MAX_CHUNKS || remaining.stream().map(ChunkWork::chunk).distinct().count() != remaining.size()) {
                throw new IllegalArgumentException("Invalid return harvest plan.");
            }
        }
    }

    private static final class Runtime {
        private final AtomicDataFile storage;
        private final Set<Chunk> unavailableChunks = new HashSet<>();
        private Plan plan;
        private int nextAttempt;
        private int cursor;
        private ServerWorld ticketWorld;
        private ChunkPos ticket;
        private int requestedAt;

        private Runtime(AtomicDataFile storage, Plan plan) {
            this.storage = storage;
            this.plan = plan;
        }

        private void save(Plan updated) throws IOException {
            storage.save(JSON.toJson(updated).getBytes(StandardCharsets.UTF_8));
            plan = updated;
        }

        private void apply(MinecraftServer server) throws IOException {
            cursor %= plan.remaining().size();
            var work = plan.remaining().get(cursor);
            ServerWorld world;
            try {
                world = VesselInspection.worldFor(server, work.plots().getFirst());
            } catch (IllegalArgumentException | IllegalStateException unavailable) {
                releaseTicket();
                if (unavailableChunks.add(work.chunk())) {
                    LOGGER.warn("Return harvest plot {} is unavailable.", work.plots().getFirst().regionId());
                }
                cursor++;
                return;
            }
            var key = work.chunk();
            var chunk = world.getChunkManager().getWorldChunk(key.x(), key.z());
            if (chunk == null) {
                if (ticket == null) {
                    ticket = new ChunkPos(key.x(), key.z());
                    ticketWorld = world;
                    requestedAt = server.getTicks();
                    world.getChunkManager().addTicket(TICKET, ticket, 0, ticket);
                } else if (server.getTicks() - requestedAt >= TICKET_TICKS - 20) {
                    releaseTicket();
                    cursor++;
                }
                return;
            }

            var attachments = (AttachmentTarget) chunk;
            String receipt = plan.passage().toString();
            if (!receipt.equals(attachments.getAttached(marker))) {
                for (var plot : work.plots()) mature(world, plot);
                attachments.setAttached(marker, receipt);
            }
            world.save(null, true, false);
            var remaining = new ArrayList<>(plan.remaining());
            remaining.remove(cursor);
            save(new Plan(plan.passage(), true, remaining));
            releaseTicket();
        }

        private void releaseTicket() {
            if (ticket != null) ticketWorld.getChunkManager().removeTicket(TICKET, ticket, 0, ticket);
            ticket = null;
            ticketWorld = null;
        }
    }

}
