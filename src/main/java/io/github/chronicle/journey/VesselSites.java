package io.github.chronicle.journey;

import io.github.chronicle.core.areas.AreaBounds;
import io.github.chronicle.core.authoring.AuthoringSite;
import io.github.chronicle.core.authoring.BlockPosition;
import io.github.chronicle.core.server.AuthoringRuntime;
import io.github.chronicle.core.spawn.SpawnBinding;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import net.minecraft.block.Blocks;
import net.minecraft.block.ChestBlock;
import net.minecraft.block.enums.ChestType;
import net.minecraft.registry.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;

/** Projects revisioned Core sites from the ship footprint in which they were registered. */
final class VesselSites {
    private VesselSites() {}

    static Map<String, AuthoringSite> sites(MinecraftServer server) {
        return AuthoringRuntime.get(server).service().state().sites();
    }

    static JourneyConfig capture(MinecraftServer server, JourneyConfig draft, JourneyConfig before,
                                 TransferJournal.Prepared evidence) {
        var vessel = draft.vessel();
        if (vessel == null) {
            if (draft.requiredComponents().stream().anyMatch(component -> component.region() != null)) {
                throw new IllegalArgumentException("Choose a ship Region before adding ship fixtures.");
            }
            return draft;
        }
        var sites = sites(server);
        var bounds = VesselRegistration.current(draft, sites, evidence).bounds();
        if (bounds.cells() > VesselInspection.MAX_CELLS) {
            throw new IllegalArgumentException("The ship Region may cover up to " + VesselInspection.MAX_CELLS + " blocks.");
        }
        var old = before == null ? null : before.vessel();
        boolean sameHull = old != null && old.region().equals(vessel.region()) && old.regionRevision() == vessel.regionRevision()
                && old.initialDestination().equals(vessel.initialDestination());
        if (old != null && !sameHull && evidence != null && evidence.leg() != null
                && (evidence.knownOrigin() || evidence.stage() == TransferJournal.Stage.COMPLETE)) {
            throw new IllegalArgumentException("The ship has already sailed. Its footprint now follows the recorded dock.");
        }
        var chests = new ArrayList<JourneyConfig.Attachment>();
        var points = new ArrayList<JourneyConfig.Attachment>();
        var components = new ArrayList<JourneyConfig.Component>();
        for (var requested : vessel.chests()) {
            var anchor = site(sites, requested, AuthoringSite.Anchor.class);
            if (!container(anchor)) throw new IllegalArgumentException(anchor.id() + " needs a single chest or barrel Block site.");
            var prior = find(sameHull ? old.chests() : List.of(), requested);
            var attached = attach(requested, prior, anchor, bounds);
            var relative = offset(attached, anchor.position(), bounds);
            if (prior == null || prior.origin() == null) {
                var world = VesselInspection.loadedWorld(server, bounds);
                var state = world.getBlockState(absolute(bounds, relative));
                if (!state.isOf(Blocks.BARREL) && (!state.isOf(Blocks.CHEST) || state.get(ChestBlock.CHEST_TYPE) != ChestType.SINGLE)) {
                    throw new IllegalArgumentException("The ship's supply site " + anchor.id() + " needs a single chest or barrel.");
                }
            }
            chests.add(attached);
        }
        for (var requested : vessel.respawnPoints()) {
            var point = site(sites, requested, AuthoringSite.Location.class);
            var prior = find(sameHull ? old.respawnPoints() : List.of(), requested);
            var attached = attach(requested, prior, point, bounds);
            projectPoint(point, attached, bounds);
            points.add(attached);
        }
        var oldComponents = sameHull ? before.requiredComponents() : List.<JourneyConfig.Component>of();
        for (var requested : draft.requiredComponents()) {
            if (requested.region() == null) {
                components.add(requested);
                continue;
            }
            var region = site(sites, requested.region(), AuthoringSite.Region.class);
            var previous = oldComponents.stream().filter(component -> samePin(component.region(), requested.region())).findFirst().orElse(null);
            var attached = attach(requested.region(), previous == null ? null : previous.region(), region, bounds);
            var min = offset(attached, region.min(), bounds);
            var max = offset(attached, region.max(), bounds);
            var blocks = previous != null && !requested.blocks().isEmpty() ? previous.blocks()
                    : captureRegion(server, bounds, region.id(), min, max);
            components.add(new JourneyConfig.Component(requested.label(), blocks, attached,
                    requested.minimumPercent(), requested.replacementTag()));
        }
        JourneyConfig.Attachment dock = null;
        if (vessel.aircraftDock() != null) {
            var requested = vessel.aircraftDock();
            var region = site(sites, requested, AuthoringSite.Region.class);
            var prior = sameHull && samePin(old.aircraftDock(), requested) ? old.aircraftDock() : null;
            dock = attach(requested, prior, region, bounds);
            aircraftDock(sites, dock, bounds);
        }
        var registered = new JourneyConfig.Vessel(vessel.name(), vessel.initialDestination(), vessel.region(), vessel.regionRevision(),
                vessel.stores(), chests, points, dock);
        var result = new JourneyConfig(draft.destinations(), draft.routes(), components, registered,
                draft.allowAshore(), draft.crewCanDepart(), draft.shipRespawns(), draft.bookClues(), draft.pirateShip(), draft.finiteResources(),
                draft.finale(), draft.returnRequired(), draft.harvestPlots());
        storeCells(sites, registered, bounds);
        return result;
    }

    static net.minecraft.util.math.Box aircraftDock(Map<String, AuthoringSite> sites, JourneyConfig.Attachment dock, AreaBounds bounds) {
        var region = site(sites, dock, AuthoringSite.Region.class);
        var min = absolute(bounds, offset(dock, region.min(), bounds));
        var max = absolute(bounds, offset(dock, region.max(), bounds));
        return new net.minecraft.util.math.Box(min.getX(), min.getY(), min.getZ(), max.getX() + 1, max.getY() + 1, max.getZ() + 1);
    }

    static boolean container(AuthoringSite.Anchor site) {
        return site.expectedBlock().equals("minecraft:chest") || site.expectedBlock().equals("minecraft:barrel");
    }

    static List<Integer> storeCells(Map<String, AuthoringSite> sites, JourneyConfig.Vessel vessel, AreaBounds bounds) {
        var result = new ArrayList<Integer>();
        for (var store : vessel.stores()) result.add(VesselSupplies.offsetCell(bounds, store));
        for (var reference : vessel.chests()) {
            var anchor = site(sites, reference, AuthoringSite.Anchor.class);
            if (!container(anchor)) throw new IllegalArgumentException("Supply site " + reference.id() + " must mark a chest or barrel.");
            result.add(VesselSupplies.offsetCell(bounds, offset(reference, anchor.position(), bounds)));
        }
        if (new HashSet<>(result).size() != result.size()) throw new IllegalArgumentException("Two supply stores point to the same chest or barrel.");
        return List.copyOf(result);
    }

    static void validate(Map<String, AuthoringSite> sites, JourneyConfig config, AreaBounds bounds) {
        storeCells(sites, config.vessel(), bounds);
        if (config.vessel().aircraftDock() != null) aircraftDock(sites, config.vessel().aircraftDock(), bounds);
        for (var component : config.requiredComponents()) {
            if (component.region() == null) continue;
            var region = site(sites, component.region(), AuthoringSite.Region.class);
            offset(component.region(), region.min(), bounds);
            offset(component.region(), region.max(), bounds);
            if (component.blocks().isEmpty()) throw new IllegalStateException("Capture the " + component.label() + " Region in the expedition editor.");
        }
        for (var reference : config.vessel().respawnPoints()) {
            projectPoint(site(sites, reference, AuthoringSite.Location.class), reference, bounds);
        }
    }

    static AuthoringSite.Location shipPoint(MinecraftServer server, SpawnBinding binding, java.util.UUID player) throws IOException {
        var config = Journey.activeConfig(server);
        if (config == null || config.vessel() == null) return null;
        for (var reference : config.vessel().respawnPoints()) {
            if (!reference.id().equals(binding.locationId())) continue;
            if (!config.shipRespawns()) throw new IllegalStateException("Ship respawns are disabled for this expedition.");
            if (reference.revision() != binding.locationRevision()) throw new IllegalStateException("Choose the current Core Point for this ship respawn.");
            var journal = Journey.requireJournal(server).current();
            if (journal != null && journal.stage().committed()) throw new IllegalStateException("The vessel is still in passage.");
            var sites = sites(server);
            var bounds = journal != null && journal.stage() == TransferJournal.Stage.IN_TRANSIT ? journal.landingAfter().bounds()
                    : VesselRegistration.current(config, sites, journal).bounds();
            if (journal != null && journal.stage() == TransferJournal.Stage.IN_TRANSIT && !journal.passengers().travelerIds().contains(player)) {
                throw new IllegalStateException("Only the traveling crew can respawn aboard the ship in transit.");
            }
            return projectPoint(site(sites, reference, AuthoringSite.Location.class), reference, bounds);
        }
        return null;
    }

    private static AuthoringSite.Location projectPoint(AuthoringSite.Location point, JourneyConfig.Attachment attached, AreaBounds bounds) {
        var origin = origin(attached);
        var min = bounds.min();
        var feet = new Vec3d(point.x() - origin.x() + min.x(), point.y() - origin.y() + min.y(), point.z() - origin.z() + min.z());
        var body = PassengerManifest.bodyAt(feet);
        var hull = VesselInspection.box(bounds);
        if (body.minX < hull.minX || body.minY < hull.minY + 1 || body.minZ < hull.minZ
                || body.maxX > hull.maxX || body.maxY > hull.maxY || body.maxZ > hull.maxZ) {
            throw new IllegalArgumentException("Respawn Point " + point.id() + " must have deck and standing space inside the ship Region.");
        }
        return new AuthoringSite.Location(point.id(), bounds.dimension(), point.revision(), feet.x, feet.y, feet.z, point.yaw(), point.pitch());
    }

    private static List<JourneyConfig.RequiredBlock> captureRegion(MinecraftServer server, AreaBounds bounds, String label,
                                                                  BlockPosition min, BlockPosition max) {
        var world = VesselInspection.loadedWorld(server, bounds);
        var blocks = new ArrayList<JourneyConfig.RequiredBlock>();
        for (int y = min.y(); y <= max.y(); y++) {
            for (int z = min.z(); z <= max.z(); z++) {
                for (int x = min.x(); x <= max.x(); x++) {
                    var position = new BlockPosition(x, y, z);
                    var state = world.getBlockState(absolute(bounds, position));
                    if (state.isAir()) continue;
                    if (!VesselTransfer.supported(state)) throw new IllegalArgumentException("Component Region " + label + " contains an unsupported transfer block.");
                    blocks.add(new JourneyConfig.RequiredBlock(position, Registries.BLOCK.getId(state.getBlock()).toString()));
                    if (blocks.size() > 512) throw new IllegalArgumentException("Component Region " + label + " may capture up to 512 blocks.");
                }
            }
        }
        if (blocks.isEmpty()) throw new IllegalArgumentException("Component Region " + label + " has no blocks to capture.");
        return List.copyOf(blocks);
    }

    private static JourneyConfig.Attachment attach(JourneyConfig.Attachment requested, JourneyConfig.Attachment saved,
                                                   AuthoringSite site, AreaBounds bounds) {
        if (saved != null && saved.origin() != null) return saved;
        if (!site.dimension().equals(bounds.dimension())) throw new IllegalArgumentException("Mark " + site.id() + " in the ship's current world.");
        return new JourneyConfig.Attachment(requested.id(), requested.revision(), bounds.min());
    }

    private static JourneyConfig.Attachment find(List<JourneyConfig.Attachment> existing, JourneyConfig.Attachment requested) {
        return existing.stream().filter(attachment -> samePin(attachment, requested)).findFirst().orElse(null);
    }

    private static boolean samePin(JourneyConfig.Attachment existing, JourneyConfig.Attachment requested) {
        return existing != null && existing.id().equals(requested.id()) && existing.revision() == requested.revision();
    }

    private static <T extends AuthoringSite> T site(Map<String, AuthoringSite> sites, JourneyConfig.Attachment reference, Class<T> expected) {
        var actual = sites.get(reference.id());
        if (!expected.isInstance(actual) || actual.revision() != reference.revision()) {
            throw new IllegalStateException("Choose the current Core site for " + reference.id() + ".");
        }
        return expected.cast(actual);
    }

    private static BlockPosition origin(JourneyConfig.Attachment reference) {
        if (reference.origin() == null) throw new IllegalStateException("Register " + reference.id() + " in the expedition editor.");
        return reference.origin();
    }

    private static BlockPosition offset(JourneyConfig.Attachment reference, BlockPosition position, AreaBounds bounds) {
        var origin = origin(reference);
        int x = position.x() - origin.x(), y = position.y() - origin.y(), z = position.z() - origin.z();
        if (x < 0 || y < 0 || z < 0 || x >= bounds.sizeX() || y >= bounds.sizeY() || z >= bounds.sizeZ()) {
            throw new IllegalArgumentException("Core site " + reference.id() + " must be inside the ship Region.");
        }
        return new BlockPosition(x, y, z);
    }

    private static BlockPos absolute(AreaBounds bounds, BlockPosition relative) {
        return new BlockPos(bounds.min().x() + relative.x(), bounds.min().y() + relative.y(), bounds.min().z() + relative.z());
    }
}
