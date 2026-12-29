package io.github.chronicle.journey;

import com.google.gson.JsonParser;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.serialization.JsonOps;
import io.github.chronicle.core.areas.AreaBounds;
import io.github.chronicle.core.areas.AreaCell;
import io.github.chronicle.core.areas.AreaSnapshot;
import io.github.chronicle.core.authoring.AuthoringSite;
import io.github.chronicle.core.campaign.SessionPhase;
import io.github.chronicle.core.server.AreaChanges;
import io.github.chronicle.core.server.AreaWorldPolicies;
import io.github.chronicle.core.server.ChestAuthoring;
import io.github.chronicle.core.server.ChronicleRuntime;
import io.github.chronicle.core.server.MapSiteAssignments;
import io.github.chronicle.core.server.RuntimeHolds;
import io.github.chronicle.core.server.SessionBuilding;
import java.io.IOException;
import java.util.List;
import java.nio.file.Files;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.block.AbstractSignBlock;
import net.minecraft.block.AbstractFireBlock;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.nbt.StringNbtReader;
import net.minecraft.registry.Registries;
import net.minecraft.registry.RegistryOps;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.WorldSavePath;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;

/** Dedicated-server transfer checkpoints for a vessel made of unbound vanilla blocks. */
final class VesselTransfer {
    static final String HOLD = "chronicle_journey:transfer";
    private static final AreaCell AIR = new AreaCell("{\"Name\":\"minecraft:air\"}", null);
    private static final Set<String> SMELTERS = Set.of("minecraft:furnace", "minecraft:smoker", "minecraft:blast_furnace");

    private VesselTransfer() {}

    static void requirePilot(MinecraftServer server) throws IOException {
        if (!server.isOnThread() || !server.isDedicated() || !Boolean.getBoolean("chronicle.journey.enableUnoccupiedTransfer")) {
            throw new IllegalStateException("Unoccupied vessel transfer requires the opt-in dedicated Journey test server.");
        }
        if (ChronicleRuntime.service(server).state().phase() == SessionPhase.ACTIVE || SessionBuilding.enabled(server)
                || RuntimeHolds.heldByOther(server, HOLD)) {
            throw new IllegalStateException("End or pause play, leave Building Mode and resolve other holds before vessel transfer.");
        }
        if (!server.getPlayerManager().getPlayerList().isEmpty()) {
            throw new IllegalStateException("All players must be disconnected for the unoccupied transfer pilot.");
        }
        var players = server.getSavePath(WorldSavePath.PLAYERDATA);
        if (Files.exists(players)) {
            try (var saved = Files.newDirectoryStream(players, "*.dat")) {
                if (saved.iterator().hasNext()) throw new IllegalStateException("Use a disposable save with no existing player data.");
            }
        }
        requireFixture(server);
    }

    static void requirePassengerPilot(MinecraftServer server) {
        if (!server.isOnThread()) throw new IllegalStateException("Departure must run on the server thread.");
        if (!server.isDedicated()) throw new IllegalStateException("Departures require a dedicated Minecraft server. LAN and e4mc hosts can preview passages.");
        if (!Boolean.getBoolean("chronicle.journey.enablePassengerTransfer")) {
            throw new IllegalStateException("Start the dedicated server with -Dchronicle.journey.enablePassengerTransfer=true");
        }
        if (SessionBuilding.enabled(server) || RuntimeHolds.heldByOther(server, HOLD)) {
            throw new IllegalStateException("Leave Building Mode and resolve other holds before vessel transfer.");
        }
        ChronicleRuntime.service(server);
        requireFixture(server);
    }

    private static void requireFixture(MinecraftServer server) {
        var loader = FabricLoader.getInstance();
        if (loader.isModLoaded("quiet_below") || loader.isModLoaded("last_council") || !MapSiteAssignments.bindings(server).isEmpty()) {
            throw new IllegalStateException("Use a Journey-only world without map assignments.");
        }
    }

    static void requireUnbound(MinecraftServer server, AreaBounds source, AreaBounds landing) {
        requireUnbound(server, source, landing, Set.of());
    }

    static void requireUnbound(MinecraftServer server, AreaBounds source, AreaBounds landing, Set<String> allowedBindings) {
        var pirate = Journey.pirateDesign(server);
        if (pirate != null && VesselSites.sites(server).get(pirate.region().id()) instanceof AuthoringSite.Region region) {
            var template = AreaBounds.from(region);
            if (VesselInspection.overlaps(template, source) || VesselInspection.overlaps(template, landing)) {
                throw new IllegalStateException("The pirate ship Region overlaps the crew ship or landing footprint.");
            }
        }
        for (var area : AreaChanges.catalog(server).areas().values()) {
            if (VesselInspection.overlaps(area.bounds(), source) || VesselInspection.overlaps(area.bounds(), landing)) {
                throw new IllegalStateException("Saved Core Region " + area.bounds().regionId() + " overlaps the crew vessel or landing footprint.");
            }
        }
        for (var binding : ChestAuthoring.service(server).state().bindings().values()) {
            if (allowedBindings.contains(binding.id())) continue;
            String dimension;
            Vec3d center;
            if (binding.typed()) {
                var target = binding.directTarget();
                dimension = target.dimension();
                center = new Vec3d(target.x() + .5, target.y() + .5, target.z() + .5);
            } else {
                var site = VesselSites.sites(server).get(binding.anchorId());
                if (!(site instanceof AuthoringSite.Anchor anchor) || anchor.revision() != binding.anchorRevision()) {
                    throw new IllegalStateException("Resolve the stale Core chest binding " + binding.id() + " before moving the ship.");
                }
                dimension = anchor.dimension();
                center = Vec3d.ofCenter(VesselInspection.position(anchor.position()));
            }
            if ((source.dimension().equals(dimension) && VesselInspection.box(source).contains(center))
                    || (landing.dimension().equals(dimension) && VesselInspection.box(landing).contains(center))) {
                throw new IllegalStateException("Core loot chest " + binding.id() + " must stay outside the ship and landing footprints. Mark onboard supplies with a Core chest or barrel Block site.");
            }
        }
    }

    static void reserve(MinecraftServer server) {
        reserve(server, null);
    }

    static void reserve(MinecraftServer server, TransferJournal.Prepared draft) {
        Journey.holdAdmission(server, draft);
        RuntimeHolds.hold(server, HOLD, "Journey vessel transfer is awaiting a saved checkpoint.");
    }

    static void validateSupported(MinecraftServer server, TransferJournal.Prepared draft) {
        validateSupported(server, draft.source(), draft.landingBefore(), draft.landingAfter());
    }

    static void validateSupported(MinecraftServer server, AreaSnapshot source, AreaSnapshot landingBefore, AreaSnapshot landingAfter) {
        if (VesselInspection.overlaps(source.bounds(), landingBefore.bounds())) {
            throw new IllegalStateException("Transfer footprints overlap.");
        }
        for (int i = 0; i < source.cells(); i++) {
            AreaCell origin = source.cell(i);
            AreaCell before = landingBefore.cell(i);
            AreaCell after = landingAfter.cell(i);
            BlockState block = decode(server, origin);
            if (!supported(block)) {
                if (source.bounds().dimension().equals(JourneyTransit.WORLD) && block.getBlock() instanceof AbstractFireBlock) {
                    throw new IllegalStateException("Put out the fire at " + position(source.bounds(), i).toShortString() + " before the ship continues.");
                }
                throw new IllegalStateException("Unsupported vessel block at " + position(source.bounds(), i).toShortString() + ".");
            }
            if (!decode(server, before).isAir() || before.blockEntityNbt() != null
                    || block.isAir() && !before.equals(after)
                    || !block.isAir() && (!origin.blockStateJson().equals(after.blockStateJson())
                    || (origin.blockEntityNbt() == null) != (after.blockEntityNbt() == null))) {
                throw new IllegalStateException("Invalid saved landing evidence.");
            }
            if (VesselLore.mayContainMarker(origin) || VesselLore.mayContainMarker(after)) {
                VesselLore.requireSameBooks(server, block, origin, position(source.bounds(), i),
                        after, position(landingAfter.bounds(), i));
            }
        }
    }

    static TransferJournal.Prepared resume(MinecraftServer server, TransferJournal journal, UUID id)
            throws IOException, CommandSyntaxException {
        var draft = journal.requirePrepared(id);
        if (!draft.stage().committed()) throw new IllegalStateException("That transfer is not awaiting a checkpoint.");
        var manifest = draft.passengers();
        if (manifest == null) requirePilot(server);
        else requirePassengerPilot(server);
        reserve(server, draft);
        validateSupported(server, draft);
        var source = draft.source();
        var before = draft.landingBefore();
        var after = draft.landingAfter();
        requireUnbound(server, source.bounds(), before.bounds());
        if (manifest != null || !draft.cargo().isEmpty()) {
            var footprints = draft.transit() != null && draft.incident() == RouteDanger.Incident.PIRATE_RAID
                    ? List.of(source.bounds(), before.bounds(), JourneyTransit.PIRATE_BERTH) : List.of(source.bounds(), before.bounds());
            DockChunks.await(server, footprints);
        }
        boolean placing = draft.stage() == TransferJournal.Stage.PLACING;
        boolean arriving = draft.stage() == TransferJournal.Stage.ARRIVING;
        Set<UUID> travelers = manifest == null ? Set.of() : manifest.travelerIds();
        boolean retiring = draft.stage() == TransferJournal.Stage.RETIRING;
        ServerWorld origin = checkedWorld(server, source.bounds(), placing || arriving ? travelers : Set.of(),
                retiring ? List.of() : draft.cargo());
        ServerWorld landing = checkedWorld(server, before.bounds(), placing ? Set.of() : travelers,
                retiring ? draft.cargo() : List.of());
        DeckTransfer.crossCheck(server, draft, origin, landing);
        if (manifest != null && !arriving) {
            var expected = placing ? source.bounds() : after.bounds();
            PassengerTravel.requireAt(server, manifest, expected);
            PassengerTravel.requireSaved(server, manifest, expected);
        }

        // Check both complete footprints before any writes. Exact before/after mixtures are replayable.
        for (int i = 0; i < source.cells(); i++) {
            AreaCell original = source.cell(i);
            var cleared = decode(server, original).isAir() ? original : AIR;
            check(server, origin, source.bounds(), i, original, placing || arriving ? original : cleared);
            check(server, landing, before.bounds(), i, placing ? before.cell(i) : after.cell(i), after.cell(i));
        }
        if (arriving) {
            PassengerTravel.arrive(server, draft, origin, landing);
            if (draft.cargo().isEmpty()) VesselInspection.requireVacantOfEntities(origin, source.bounds(), "Source vessel");
            var next = draft.cargo().isEmpty() ? TransferJournal.Stage.RETIRING : TransferJournal.Stage.STOWING;
            var updated = journal.advance(id, draft.stage(), next);
            reserve(server, updated);
            return updated;
        }
        if (draft.stage() == TransferJournal.Stage.STOWING) {
            DeckTransfer.stow(server, draft, origin, landing);
            var updated = journal.advance(id, draft.stage(), TransferJournal.Stage.RETIRING);
            reserve(server, updated);
            return updated;
        }
        if (retiring) DeckTransfer.unload(draft, landing);
        AreaSnapshot writing = placing ? after : source;
        ServerWorld world = placing ? landing : origin;
        for (int i = 0; i < writing.cells(); i++) {
            AreaCell planned = writing.cell(i);
            AreaCell done = placing || decode(server, planned).isAir() ? planned : AIR;
            AreaCell live = read(server, world, writing.bounds(), i);
            if (live.equals(done)) continue;
            AreaCell expected = placing ? before.cell(i) : source.cell(i);
            if (!live.equals(expected)) throw conflict(world, writing.bounds(), i);
            BlockPos pos = position(writing.bounds(), i);
            AreaWorldPolicies.validateCell(world, pos, live, done);
            write(server, world, pos, done);
        }
        for (int i = 0; i < source.cells(); i++) {
            AreaCell original = source.cell(i);
            AreaCell wanted = placing || decode(server, original).isAir() ? original : AIR;
            check(server, origin, source.bounds(), i, wanted, wanted);
            check(server, landing, after.bounds(), i, after.cell(i), after.cell(i));
        }
        AreaWorldPolicies.durable(server, writing.bounds());
        if (!server.saveAll(true, true, true)) throw new IOException("Minecraft did not confirm the Journey world save.");
        var retirement = draft.cargo().isEmpty() ? TransferJournal.Stage.RETIRING : TransferJournal.Stage.STOWING;
        var next = placing ? (manifest == null ? retirement : TransferJournal.Stage.ARRIVING)
                : TransferJournal.Stage.COMPLETE;
        if (next == TransferJournal.Stage.COMPLETE && draft.transit() != null) {
            long start = JourneyTransit.now(server);
            var incident = draft.incident();
            var random = ThreadLocalRandom.current();
            var bounds = draft.landingAfter().bounds();
            boolean pirate = incident == RouteDanger.Incident.PIRATE_RAID;
            var pendingRaider = draft.transit().raid();
            var raid = pirate ? PirateRaid.plan(server, bounds, pendingRaider == null ? Journey.raidDuration(server, draft.route())
                    : pendingRaider.seconds(), pendingRaider == null ? null : pendingRaider.template()) : null;
            int duration = pirate ? (raid == null ? 0 : raid.seconds() * 20) : incident.durationTicks;
            var impacts = raid != null ? StormDebris.cannonPlan(server, bounds, raid, start, random)
                    : StormDebris.plan(server, incident, bounds, start, random);
            var underway = journal.enterTransit(id, start + duration,
                    StormLightning.schedule(incident, start, draft.passengers().travelers(), random),
                    impacts, raid);
            release(server);
            JourneyTransit.tellCrew(server, underway, pirate
                    ? (raid == null ? "The ship loses the pirates in the clouds." : "Pirates alongside. The ship is stopped. Take cover or find your own way across.")
                    : incident.cue + " Stay aboard while the ship rides it out.");
            return underway;
        }
        var completed = journal.advance(id, draft.stage(), next);
        if (next == TransferJournal.Stage.COMPLETE) {
            release(server);
            if (manifest != null && JourneyTransit.WORLD.equals(origin.getRegistryKey().getValue().toString())) {
                JourneyTransit.clear(server);
                JourneyTransit.tellCrew(server, completed, completed.incident() == RouteDanger.Incident.PIRATE_RAID
                        ? "The ship has escaped the pirates and reached its destination."
                        : "The storm has cleared and the ship has reached its destination.");
            }
            JourneyTravelEvents.publishCompleted(server, completed);
        } else {
            reserve(server, completed);
        }
        return completed;
    }

    private static void release(MinecraftServer server) {
        RuntimeHolds.release(server, HOLD);
        Journey.releaseAdmission(server);
    }

    static boolean supported(BlockState state) {
        var id = Registries.BLOCK.getId(state.getBlock());
        if (!id.getNamespace().equals("minecraft") || !state.getFluidState().isEmpty()) return false;
        String path = id.getPath();
        return state.isAir() || state.isOf(Blocks.CHEST) || state.isOf(Blocks.BARREL) || state.isOf(Blocks.LECTERN)
                || isVanillaSmelter(id.toString())
                || state.getBlock() instanceof AbstractSignBlock
                || state.isOf(Blocks.CARTOGRAPHY_TABLE) || state.isOf(Blocks.STONE) || state.isOf(Blocks.GLASS)
                || state.isOf(Blocks.IRON_BLOCK) || path.endsWith("_planks")
                || path.endsWith("_log") || path.endsWith("_wood") || path.endsWith("_wool") || path.endsWith("_concrete");
    }

    static boolean isVanillaSmelter(BlockState state) {
        return isVanillaSmelter(Registries.BLOCK.getId(state.getBlock()).toString());
    }

    static boolean isVanillaSmelter(String id) { return SMELTERS.contains(id); }

    private static ServerWorld checkedWorld(MinecraftServer server, AreaBounds bounds, Set<UUID> travelers, List<DeckCargo> cargo) {
        ServerWorld world = VesselInspection.loadedWorld(server, bounds);
        AreaWorldPolicies.validate(server, bounds);
        if (cargo.isEmpty()) VesselInspection.requireVacantOfEntities(world, bounds, "Transfer footprint", travelers);
        else DeckTransfer.requireClear(world, bounds, travelers, cargo);
        return world;
    }

    private static AreaCell read(MinecraftServer server, ServerWorld world, AreaBounds bounds, int index) {
        BlockPos pos = position(bounds, index);
        return VesselInspection.captureCell(server, world, bounds, pos, world.getBlockState(pos));
    }

    private static void check(MinecraftServer server, ServerWorld world, AreaBounds bounds, int index, AreaCell before, AreaCell after) {
        AreaCell live = read(server, world, bounds, index);
        if (!live.equals(before) && !live.equals(after)) throw conflict(world, bounds, index);
    }

    private static IllegalStateException conflict(ServerWorld world, AreaBounds bounds, int index) {
        return new IllegalStateException("Journey evidence conflict in " + bounds.dimension() + " at "
                + position(bounds, index).toShortString() + ". The transfer remains reserved.");
    }

    static BlockPos position(AreaBounds b, int index) {
        int row = index / b.sizeX();
        return new BlockPos(b.min().x() + index % b.sizeX(), b.min().y() + row / b.sizeZ(), b.min().z() + row % b.sizeZ());
    }

    static BlockState decode(MinecraftServer server, AreaCell cell) {
        return BlockState.CODEC.parse(RegistryOps.of(JsonOps.INSTANCE, server.getRegistryManager()),
                JsonParser.parseString(cell.blockStateJson())).getOrThrow();
    }

    static void write(MinecraftServer server, ServerWorld world, BlockPos pos, AreaCell cell)
            throws CommandSyntaxException {
        BlockState desired = decode(server, cell);
        BlockEntity replacement = null;
        if (cell.blockEntityNbt() != null) {
            var nbt = StringNbtReader.parse(cell.blockEntityNbt());
            replacement = BlockEntity.createFromNbt(pos, desired, nbt, server.getRegistryManager());
            if (replacement == null) throw new IllegalStateException("Cannot reconstruct block entity at " + pos.toShortString() + ".");
        }
        world.removeBlockEntity(pos);
        world.setBlockState(pos, desired, (Block.FORCE_STATE | Block.SKIP_DROPS | Block.MOVED) | Block.NOTIFY_LISTENERS);
        if (!world.getBlockState(pos).equals(desired)) throw new IllegalStateException("Vessel write refused at " + pos.toShortString() + ".");
        if (replacement != null) {
            world.addBlockEntity(replacement);
            replacement.markDirty();
        }
        world.getChunk(pos).setNeedsSaving(true);
    }
}
