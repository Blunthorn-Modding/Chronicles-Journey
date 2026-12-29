package io.github.chronicle.journey;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import io.github.chronicle.core.areas.AreaBounds;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityType;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.StringNbtReader;
import net.minecraft.registry.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;

/** Optional Fabric 1.21.1 integration using each installed vehicle's native save format. */
final class DeckTransfer {
    private DeckTransfer() {}

    static void validateTransitCargo(ServerWorld world, TransferJournal.Prepared passage) {
        for (var entry : passage.cargo()) restore(world, passage.landingAfter().bounds(), entry);
    }

    static void observeRemoval(Entity entity, ServerWorld world, TransferJournal journal) {
        var reason = entity.getRemovalReason();
        if (journal == null || reason == null || !reason.shouldDestroy()) return;
        try {
            var passage = journal.current();
            if (passage == null || passage.stage() != TransferJournal.Stage.IN_TRANSIT
                    || !world.getRegistryKey().getValue().toString().equals(passage.landingAfter().bounds().dimension())) return;
            var expected = passage.cargo().stream().filter(entry -> entry.id().equals(entity.getUuid())).findFirst();
            if (expected.isEmpty() || !expected.get().type().equals(type(entity))) return;
            // A provider that can no longer read the saved entity must not certify its disappearance.
            restore(world, passage.landingAfter().bounds(), expected.get());
            journal.retireTransitCargo(passage.id(), entity.getUuid(), type(entity));
        } catch (IOException | RuntimeException failure) {
            org.slf4j.LoggerFactory.getLogger("chronicle_journey").error("Transit cargo removal could not be saved; original evidence retained", failure);
        }
    }

    static List<DeckCargo> inspect(ServerWorld world, AreaBounds bounds, Set<UUID> travelers) {
        var hull = VesselInspection.box(bounds);
        var cargo = new ArrayList<DeckCargo>();
        var config = Journey.activeConfig(world.getServer());
        var dock = config == null || config.vessel() == null ? null : config.vessel().aircraftDock();
        var berth = dock == null ? null : VesselSites.aircraftDock(VesselSites.sites(world.getServer()), dock, bounds);
        for (var entity : world.getOtherEntities(null, hull, entity -> !(entity instanceof ServerPlayerEntity))) {
            String type = type(entity);
            if (!supported(type)) throw new IllegalStateException("Remove " + type + " from the ship before departure.");
            if (entity.hasPassengers() || entity.hasVehicle()) {
                throw new IllegalStateException("Dismount aircraft and cushions before departure.");
            }
            if (!inside(hull, entity.getBoundingBox())) throw new IllegalStateException("Keep the entire " + type + " inside the ship Region.");
            if (DeckCargo.aircraft(type) && (berth == null || !inside(berth, entity.getBoundingBox()))) {
                throw new IllegalStateException("Park the aircraft fully inside the ship's configured Aircraft dock Region.");
            }
            if (entity.getVelocity().horizontalLengthSquared() > 0.0004 || Math.abs(entity.getVelocity().y) > 0.1) {
                throw new IllegalStateException("Let the aircraft and cushions come to rest before departure.");
            }
            requireDeck(world, entity);
            Vec3d local = entity.getPos().subtract(bounds.min().x(), bounds.min().y(), bounds.min().z());
            var entry = new DeckCargo(entity.getUuid(), type, local.x, local.y, local.z, snapshot(entity).toString());
            // Refuse an incompatible mod build before charging supplies or altering either world.
            restore(world, bounds, entry);
            cargo.add(entry);
        }
        cargo.sort(Comparator.comparing(DeckCargo::id));
        var result = DeckCargo.validate(cargo, bounds);
        requireClear(world, bounds, travelers, result);
        return result;
    }

    private static boolean supported(String type) {
        if (!DeckCargo.supported(type)) return false;
        var loader = FabricLoader.getInstance();
        if (DeckCargo.aircraft(type)) return loader.isModLoaded("immersive_aircraft");
        if (type.equals("minecraft:cushion")) {
            return loader.isModLoaded("vanillabackport") || loader.isModLoaded("cushcush");
        }
        return loader.isModLoaded("cushionbackport");
    }

    private static String type(Entity entity) { return Registries.ENTITY_TYPE.getId(entity.getType()).toString(); }

    /** A parked plane can settle between review and confirmation. Commit the exact live state. */
    static DeckCargo forReview(DeckCargo entry) {
        if (!DeckCargo.aircraft(entry.type())) return entry;
        try {
            var data = StringNbtReader.parse(entry.nbt());
            for (String key : List.of("Pos", "Rotation", "Motion", "OnGround", "FallDistance")) data.remove(key);
            return new DeckCargo(entry.id(), entry.type(), Math.floor(entry.x()), Math.floor(entry.y()),
                    Math.floor(entry.z()), data.toString());
        } catch (CommandSyntaxException invalid) {
            throw new IllegalStateException("Invalid aircraft review data.", invalid);
        }
    }

    private static boolean inside(Box outer, Box inner) {
        return inner.minX >= outer.minX && inner.minY >= outer.minY && inner.minZ >= outer.minZ
                && inner.maxX <= outer.maxX && inner.maxY <= outer.maxY && inner.maxZ <= outer.maxZ;
    }

    private static void requireDeck(ServerWorld world, Entity entity) {
        var box = entity.getBoundingBox();
        if (world.getBlockCollisions(entity, box).iterator().hasNext()
                || !world.getBlockCollisions(entity, box.offset(0, -0.05, 0)).iterator().hasNext()) {
            throw new IllegalStateException("Set " + type(entity) + " on a clear, solid deck before departure.");
        }
    }

    private static NbtCompound snapshot(Entity entity) {
        var data = new NbtCompound();
        if (!entity.saveNbt(data) || data.contains("Passengers") || !entity.isAlive()) {
            throw new IllegalStateException("Cannot safely save occupied or damaged deck cargo.");
        }
        return data;
    }

    private static NbtCompound data(DeckCargo entry) {
        try {
            var data = StringNbtReader.parse(entry.nbt());
            if (!entry.type().equals(data.getString("id")) || !entry.id().equals(data.getUuid("UUID"))
                    || data.contains("Passengers") || !supported(entry.type())) {
                throw new IllegalStateException("The saved deck cargo needs its original mod and identity.");
            }
            return data;
        } catch (CommandSyntaxException | IllegalArgumentException badData) {
            throw new IllegalStateException("Invalid saved aircraft or cushion data.", badData);
        }
    }

    private static Vec3d position(AreaBounds bounds, DeckCargo entry) {
        return new Vec3d(bounds.min().x() + entry.x(), bounds.min().y() + entry.y(), bounds.min().z() + entry.z());
    }

    private static Entity restore(ServerWorld world, AreaBounds bounds, DeckCargo entry) {
        var saved = data(entry);
        var rebuilt = EntityType.getEntityFromNbt(saved.copy(), world)
                .orElseThrow(() -> new IllegalStateException("Cannot reconstruct " + entry.type() + "."));
        if (!saved.equals(snapshot(rebuilt))) {
            throw new IllegalStateException("The installed mod cannot preserve the complete state of " + entry.type() + ".");
        }
        rebuilt.refreshPositionAndAngles(position(bounds, entry), rebuilt.getYaw(), rebuilt.getPitch());
        if (!inside(VesselInspection.box(bounds), rebuilt.getBoundingBox())) {
            throw new IllegalStateException("The restored vehicle would extend beyond the ship.");
        }
        return rebuilt;
    }

    static void crossCheck(MinecraftServer server, TransferJournal.Prepared draft, ServerWorld origin, ServerWorld landing) {
        var cargo = draft.cargo();
        boolean retiring = draft.stage() == TransferJournal.Stage.RETIRING;
        boolean stowing = draft.stage() == TransferJournal.Stage.STOWING;
        for (var entry : cargo) {
            Entity live = null;
            for (var world : server.getWorlds()) {
                var candidate = world.getEntity(entry.id());
                if (candidate == null) continue;
                if (live != null) throw new IllegalStateException("Duplicate aircraft or cushion identity. Transfer remains reserved.");
                live = candidate;
            }
            if (live == null) {
                if (!stowing && !retiring) throw new IllegalStateException("A reviewed aircraft or cushion is missing from the source ship.");
                continue;
            }
            var expected = retiring ? draft.landingAfter().bounds() : draft.source().bounds();
            var actual = snapshot(live);
            var saved = retiring ? snapshot(restore(landing, expected, entry)) : data(entry);
            if (live.getWorld() != (retiring ? landing : origin) || !live.getPos().equals(position(expected, entry))
                    || !saved.equals(actual)) {
                throw new IllegalStateException("An aircraft or cushion changed during transfer. Resolve the saved checkpoint first.");
            }
        }
    }

    static void requireClear(ServerWorld world, AreaBounds bounds, Set<UUID> travelers, List<DeckCargo> cargo) {
        var allowed = new HashSet<>(travelers);
        for (var entry : cargo) allowed.add(entry.id());
        if (!world.getOtherEntities(null, VesselInspection.box(bounds), entity -> !allowed.contains(entity.getUuid())).isEmpty()) {
            throw new IllegalStateException("The ship contains an unreviewed player or entity.");
        }
    }

    static void stow(MinecraftServer server, TransferJournal.Prepared draft, ServerWorld origin, ServerWorld landing) throws IOException {
        // Check the whole batch against the constructed deck before removing any originals.
        for (var entry : draft.cargo()) requireDeck(landing, restore(landing, draft.landingAfter().bounds(), entry));
        for (var entry : draft.cargo()) {
            var entity = origin.getEntity(entry.id());
            if (entity != null) entity.discard();
        }
        VesselInspection.requireVacantOfEntities(origin, draft.source().bounds(), "Source vessel");
        if (!server.saveAll(true, true, true)) throw new IOException("Minecraft did not confirm the stowed cargo checkpoint.");
    }

    static void unload(TransferJournal.Prepared draft, ServerWorld landing) {
        for (var entry : draft.cargo()) {
            if (landing.getEntity(entry.id()) != null) continue;
            var entity = restore(landing, draft.landingAfter().bounds(), entry);
            requireDeck(landing, entity);
            if (!landing.spawnEntity(entity) || landing.getEntity(entry.id()) != entity) {
                throw new IllegalStateException("Minecraft refused to place " + entry.type() + ". Transfer remains reserved.");
            }
        }
    }
}
