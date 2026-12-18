package io.github.chronicle.journey;

import io.github.chronicle.core.areas.AreaCell;
import io.github.chronicle.core.areas.AreaSnapshot;
import io.github.chronicle.core.authoring.AuthoringSite;
import io.github.chronicle.core.content.ChestBinding;
import io.github.chronicle.core.content.ChestTarget;
import io.github.chronicle.core.loot.LootType;
import io.github.chronicle.core.server.ChestAuthoring;
import io.github.chronicle.core.server.GameSetupTools;
import io.github.chronicle.core.server.TypedChestLoot;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.ChestBlock;
import net.minecraft.block.enums.ChestType;
import net.minecraft.registry.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.world.EmptyBlockView;

/** Projects the immutable pirate blueprint into editable physical loot fixtures. */
final class PirateFixtures {
    private static final String FIXTURE_PREFIX = "journey:pirate_chest_";

    private PirateFixtures() {}

    static JourneyUi.Pirates view(MinecraftServer server, PirateShip.Design design) {
        if (design == null) return new JourneyUi.Pirates("", "Choose a pirate ship Region.", false, List.of(), List.of(), List.of());
        try {
            var blueprint = PirateShip.blueprint(server, design);
            var tables = tables(server);
            ServerWorld world = null;
            String status = "Published pirate ship template.";
            try {
                requireCurrentGeometry(server, design, blueprint);
                world = VesselInspection.loadedWorld(server, blueprint.bounds());
            } catch (IllegalArgumentException | IllegalStateException unavailable) {
                status = unavailable.getMessage();
            }
            var bindings = bindings(server, blueprint.bounds().dimension());
            return new JourneyUi.Pirates(design.region().id(), status, true,
                    loot(server, blueprint, world, bindings, tables), cannons(server, blueprint, world), tableChoices(tables));
        } catch (IOException | IllegalArgumentException | IllegalStateException unavailable) {
            return new JourneyUi.Pirates(design.region().id(), unavailable.getMessage(), false, List.of(), List.of(), List.of());
        }
    }

    static String edit(ServerCommandSource source, PirateShip.Design design, JourneyUi.Action action, String value) throws IOException {
        var denied = GameSetupTools.guardReason(source, GameSetupTools.Guard.EDIT);
        if (denied != null) throw new IllegalStateException(denied);
        if (io.github.chronicle.core.server.RuntimeHolds.reason(source.getServer()) != null) {
            throw new IllegalStateException("Finish pending operations before editing pirate loot.");
        }
        if (design == null) throw new IllegalStateException("Choose and publish a pirate ship Region first.");
        var request = Request.parse(value);
        var blueprint = PirateShip.blueprint(source.getServer(), design);
        requireCurrentGeometry(source.getServer(), design, blueprint);
        var fixture = fixture(source.getServer(), blueprint, request.key());
        var world = VesselInspection.loadedWorld(source.getServer(), blueprint.bounds());
        requireCurrent(world, fixture);
        var target = target(blueprint, fixture);
        return switch (action) {
            case BIND_LOOT -> bind(source, request, target);
            case CLEAR_LOOT -> clear(source, request, target);
            default -> throw new IllegalArgumentException("Unsupported pirate loot action.");
        };
    }

    private static String bind(ServerCommandSource source, Request request, ChestTarget target) throws IOException {
        if (request.table().isEmpty()) throw new IllegalArgumentException("Choose a loot table.");
        LootType table = TypedChestLoot.types(source.getServer()).get(request.table());
        if (table == null) throw new IllegalArgumentException("The selected loot table is no longer available.");
        if (!table.books().isEmpty()) throw new IllegalArgumentException("Pirate ship loot tables may not contain Books & Lore deliveries.");
        var existing = bindingAt(source.getServer(), target);
        if (existing != null && existing.directBook() != null) {
            throw new IllegalStateException("Clear the Books & Lore delivery before assigning this pirate loot table.");
        }
        var binding = TypedChestLoot.bindAt(source, table.id(), target, request.revision());
        return "Bound " + fixtureLabel(target) + " to " + table.label() + ".";
    }

    private static String clear(ServerCommandSource source, Request request, ChestTarget target) throws IOException {
        if (!request.table().isEmpty()) throw new IllegalArgumentException("Clear binding requests must not select a loot table.");
        TypedChestLoot.unbindAt(source, target, request.revision());
        return "Cleared the loot binding at " + fixtureLabel(target) + ".";
    }

    private static List<JourneyUi.LootChest> loot(MinecraftServer server, AreaSnapshot blueprint, ServerWorld world,
                                                   Map<BlockPos, ChestBinding> bindings, Map<String, LootType> tables) {
        var rows = new ArrayList<JourneyUi.LootChest>();
        var published = new java.util.HashSet<BlockPos>();
        for (int index = 0; index < blueprint.cells(); index++) {
            var state = VesselTransfer.decode(server, blueprint.cell(index));
            if (!container(state)) continue;
            var pos = VesselTransfer.position(blueprint.bounds(), index);
            published.add(pos);
            var binding = bindings.get(pos);
            var current = world == null ? "Source unavailable. Showing the saved fixture." : current(world, blueprint.cell(index), pos, state);
            String table = binding == null ? "" : binding.lootType();
            long revision = binding == null ? 0 : binding.revision();
            String status = current == null ? bindingStatus(binding, tables, state) : current;
            boolean editable = current == null && (binding == null || binding.typed());
            rows.add(new JourneyUi.LootChest(key(blueprint, state, pos), containerLabel(state), pos.toShortString(), table, status, revision, editable));
        }
        for (int index = 0; world != null && index < blueprint.cells(); index++) {
            var pos = VesselTransfer.position(blueprint.bounds(), index);
            if (published.contains(pos) || !container(world.getBlockState(pos))) continue;
            var binding = bindings.get(pos);
            rows.add(new JourneyUi.LootChest("unpublished:" + fingerprint(blueprint.bounds().dimension(), pos, world.getBlockState(pos)), containerLabel(world.getBlockState(pos)), pos.toShortString(),
                    binding == null ? "" : binding.lootType(),
                    binding == null ? "New container: publish the pirate ship template before binding loot."
                            : "This existing binding needs a published pirate ship template.",
                    binding == null ? 0 : binding.revision(), false));
        }
        return List.copyOf(rows);
    }

    private static List<JourneyUi.Cannon> cannons(MinecraftServer server, AreaSnapshot blueprint, ServerWorld world) {
        var build = new LinkedHashMap<BlockPos, BlockState>();
        for (int index = 0; index < blueprint.cells(); index++) {
            var state = VesselTransfer.decode(server, blueprint.cell(index));
            if (!state.isAir()) build.put(VesselTransfer.position(blueprint.bounds(), index), state);
        }
        var safeTiles = safeTiles(build);
        var live = world == null ? Map.<BlockPos, BlockState>of() : liveBuild(blueprint, world);
        var liveSafeTiles = safeTiles(live);
        var rows = new ArrayList<JourneyUi.Cannon>();
        int ordinal = 0;
        for (var entry : build.entrySet()) {
            if (!PirateCannon.isCannon(entry.getValue())) continue;
            ordinal++;
            var cannon = entry.getKey();
            var facing = PirateCannon.facing(entry.getValue());
            var station = PirateShip.cannonStation(cannon, entry.getValue(), safeTiles);
            String status;
            if (world == null) status = station == null ? "No clear gunner tile in the template." : "Showing the saved cannon.";
            else if (!world.getBlockState(cannon).equals(entry.getValue())) status = "Changed since publication: update the template.";
            else if (station == null) status = "No clear gunner tile.";
            else if (PirateShip.cannonStation(cannon, entry.getValue(), liveSafeTiles) == null) status = "No clear gunner tile.";
            else if (stationChanged(build, world, station)) status = "Changed since publication: update the template.";
            else status = "Ready.";
            rows.add(new JourneyUi.Cannon("Cannon " + ordinal, cannon.toShortString(), facing.asString(), status));
        }
        for (int index = 0; world != null && index < blueprint.cells(); index++) {
            var pos = VesselTransfer.position(blueprint.bounds(), index);
            if ((build.containsKey(pos) && PirateCannon.isCannon(build.get(pos))) || !PirateCannon.isCannon(world.getBlockState(pos))) continue;
            rows.add(new JourneyUi.Cannon("Unpublished cannon", pos.toShortString(), PirateCannon.facing(world.getBlockState(pos)).asString(),
                    "New cannon: publish the pirate ship template."));
        }
        return List.copyOf(rows);
    }

    private static Map<BlockPos, BlockState> liveBuild(AreaSnapshot blueprint, ServerWorld world) {
        var build = new LinkedHashMap<BlockPos, BlockState>();
        for (int index = 0; index < blueprint.cells(); index++) {
            var pos = VesselTransfer.position(blueprint.bounds(), index);
            var state = world.getBlockState(pos);
            if (!state.isAir()) build.put(pos, state);
        }
        return build;
    }

    private static boolean stationChanged(Map<BlockPos, BlockState> published, ServerWorld world, BlockPos station) {
        return !matches(published, world, station.down()) || !matches(published, world, station) || !matches(published, world, station.up());
    }

    private static boolean matches(Map<BlockPos, BlockState> published, ServerWorld world, BlockPos pos) {
        return world.getBlockState(pos).equals(published.getOrDefault(pos, Blocks.AIR.getDefaultState()));
    }

    private static Map<String, LootType> tables(MinecraftServer server) {
        return TypedChestLoot.types(server);
    }

    private static List<JourneyUi.LootChoice> tableChoices(Map<String, LootType> tables) {
        return tables.values().stream().filter(table -> table.books().isEmpty())
                .sorted(Comparator.comparing(LootType::label, String.CASE_INSENSITIVE_ORDER).thenComparing(LootType::id))
                .map(table -> new JourneyUi.LootChoice(table.id(), table.label())).toList();
    }

    static Map<BlockPos, ChestBinding> bindings(MinecraftServer server, String dimension) {
        var result = new HashMap<BlockPos, ChestBinding>();
        for (var binding : ChestAuthoring.service(server).state().bindings().values()) {
            if (!binding.typed() || !binding.directTarget().dimension().equals(dimension)) continue;
            var target = binding.directTarget();
            result.put(new BlockPos(target.x(), target.y(), target.z()), binding);
        }
        return result;
    }

    private static ChestBinding bindingAt(MinecraftServer server, ChestTarget target) {
        return ChestAuthoring.service(server).state().bindings().values().stream().filter(ChestBinding::typed)
                .filter(binding -> binding.directTarget().dimension().equals(target.dimension())
                        && binding.directTarget().x() == target.x() && binding.directTarget().y() == target.y()
                        && binding.directTarget().z() == target.z()).findFirst().orElse(null);
    }

    private static Fixture fixture(MinecraftServer server, AreaSnapshot blueprint, String key) {
        for (int index = 0; index < blueprint.cells(); index++) {
            var state = VesselTransfer.decode(server, blueprint.cell(index));
            if (!container(state)) continue;
            var pos = VesselTransfer.position(blueprint.bounds(), index);
            if (key(blueprint, state, pos).equals(key)) return new Fixture(state, pos);
        }
        throw new IllegalArgumentException("That pirate loot fixture is no longer in the published template.");
    }

    private static ChestTarget target(AreaSnapshot blueprint, Fixture fixture) {
        var pos = fixture.pos();
        String block = Registries.BLOCK.getId(fixture.state().getBlock()).toString();
        return new ChestTarget(FIXTURE_PREFIX + fixture.id(blueprint.bounds().dimension()), 1, blueprint.bounds().dimension(),
                pos.getX(), pos.getY(), pos.getZ(), block);
    }

    static ChestTarget target(MinecraftServer server, AreaSnapshot blueprint, int index) {
        var state = VesselTransfer.decode(server, blueprint.cell(index));
        if (!container(state) || !single(state) || blueprint.cell(index).blockEntityNbt() == null) {
            throw new IllegalArgumentException("Pirate loot needs a single chest or barrel in the template.");
        }
        return target(blueprint, new Fixture(state, VesselTransfer.position(blueprint.bounds(), index)));
    }

    private static void requireCurrent(ServerWorld world, Fixture fixture) {
        String problem = current(world, null, fixture.pos(), fixture.state());
        if (problem != null) throw new IllegalStateException("Cannot change this loot binding: " + problem);
    }

    private static String current(ServerWorld world, AreaCell expectedCell, BlockPos pos, BlockState expected) {
        if (!world.getBlockState(pos).equals(expected)) return "Changed since publication: update the template.";
        if (world.getBlockEntity(pos) == null) return "Missing container data: update the template.";
        if (expectedCell != null && expectedCell.blockEntityNbt() == null) return "The published template omitted this container data.";
        if (!single(expected)) return "Double chests are not supported for pirate loot.";
        return null;
    }

    private static String bindingStatus(ChestBinding binding, Map<String, LootType> tables, BlockState fixture) {
        if (binding == null) return "Unbound.";
        if (!binding.typed()) return "This position has an incompatible Core chest binding.";
        String expected = Registries.BLOCK.getId(fixture.getBlock()).toString();
        if (!binding.directTarget().expectedBlock().equals(expected)) return "Binding expects " + binding.directTarget().expectedBlock()
                + "; update or clear the stale binding.";
        if (binding.directBook() != null) return "Bound chest has a Books & Lore delivery and cannot be used for a pirate ship.";
        var table = tables.get(binding.lootType());
        if (table == null) return "Bound table is unavailable: " + binding.lootType() + ".";
        if (!table.books().isEmpty()) return "Bound table contains Books & Lore deliveries and cannot be used for a pirate ship.";
        return "Bound to " + table.label() + ".";
    }

    private static boolean container(BlockState state) {
        return state.isOf(Blocks.BARREL) || state.isOf(Blocks.CHEST) || state.isOf(Blocks.TRAPPED_CHEST);
    }

    private static String containerLabel(BlockState state) {
        if (state.isOf(Blocks.BARREL)) return "Barrel";
        return state.isOf(Blocks.TRAPPED_CHEST) ? "Trapped chest" : "Chest";
    }

    private static boolean single(BlockState state) {
        return state.isOf(Blocks.BARREL) || (!state.isOf(Blocks.CHEST) && !state.isOf(Blocks.TRAPPED_CHEST))
                || state.get(ChestBlock.CHEST_TYPE) == ChestType.SINGLE;
    }

    private static List<BlockPos> safeTiles(Map<BlockPos, BlockState> build) {
        var safe = new ArrayList<BlockPos>();
        for (var entry : build.entrySet()) {
            var floor = entry.getKey();
            if (!PirateCannon.isCannon(entry.getValue())
                    && entry.getValue().isSideSolidFullSquare(EmptyBlockView.INSTANCE, floor, Direction.UP)
                    && clear(build, floor.up()) && clear(build, floor.up(2))) safe.add(floor.up());
        }
        return safe;
    }

    private static boolean clear(Map<BlockPos, BlockState> build, BlockPos pos) {
        var state = build.get(pos);
        return state == null || state.getCollisionShape(EmptyBlockView.INSTANCE, pos).isEmpty();
    }

    private static String key(AreaSnapshot blueprint, BlockState state, BlockPos pos) {
        return "fixture:" + fingerprint(blueprint.bounds().dimension(), pos, state);
    }

    private static String fingerprint(String dimension, BlockPos pos, BlockState state) {
        String identity = dimension + "|" + pos.getX() + "|" + pos.getY() + "|" + pos.getZ() + "|"
                + Registries.BLOCK.getId(state.getBlock());
        return TransferJournal.fingerprint(identity.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    private static void requireCurrentGeometry(MinecraftServer server, PirateShip.Design design, AreaSnapshot blueprint) {
        var site = VesselSites.sites(server).get(design.region().id());
        if (!(site instanceof AuthoringSite.Region region) || !blueprint.bounds().matches(region)) {
            throw new IllegalStateException("The pirate ship Region changed. Update its pirate ship template in Core Regions.");
        }
    }

    private static String fixtureLabel(ChestTarget target) {
        return "pirate container at " + target.x() + " " + target.y() + " " + target.z();
    }

    private record Fixture(BlockState state, BlockPos pos) {
        String id(String dimension) { return fingerprint(dimension, pos, state).substring(0, 43); }
    }

    private record Request(String key, long revision, String table) {
        static Request parse(String value) {
            var fields = value == null ? new String[0] : value.split("\\|", -1);
            if (fields.length != 3 || fields[0].length() > 96 || fields[2].length() > 128) {
                throw new IllegalArgumentException("Invalid pirate loot request.");
            }
            try {
                long revision = Long.parseLong(fields[1]);
                if (revision < 0) throw new NumberFormatException();
                return new Request(fields[0], revision, fields[2]);
            } catch (NumberFormatException malformed) {
                throw new IllegalArgumentException("Invalid pirate loot binding revision.");
            }
        }
    }
}
