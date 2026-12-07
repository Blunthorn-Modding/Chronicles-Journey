package io.github.chronicle.journey;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import io.github.chronicle.core.areas.AreaBounds;
import io.github.chronicle.core.areas.AreaSnapshot;
import io.github.chronicle.core.authoring.BlockPosition;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.block.Blocks;
import net.minecraft.block.ChestBlock;
import net.minecraft.block.enums.ChestType;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.inventory.Inventory;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.nbt.StringNbtReader;
import net.minecraft.registry.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;

/** Counts and debits detached copies of supply stores in authored order. */
final class VesselSupplies {
    private VesselSupplies() {}

    static Map<String, Integer> costs(JourneyConfig.Route route, PassengerManifest manifest) {
        var costs = new LinkedHashMap<String, Integer>();
        for (var supply : route.supplies()) {
            if (manifest == null && (supply.basis() == JourneyConfig.Basis.TRAVELER
                    || supply.basis() == JourneyConfig.Basis.DISTANCE_TRAVELER)) {
                throw new IllegalStateException("Use passenger passage for a per-traveler supply cost.");
            }
            var plain = plainItem(supply.item());
            int travelers = manifest == null ? 0 : manifest.travelers().size();
            costs.put(supply.item(), amount(supply, plain.getMaxCount(), route.distance(), travelers));
        }
        return costs;
    }

    static int amount(JourneyConfig.Cost supply, int stackSize, int distance, int travelers) {
        int multiplier = switch (supply.basis()) {
            case FIXED -> 1;
            case DISTANCE -> distance;
            case TRAVELER -> travelers;
            case DISTANCE_TRAVELER -> distance * travelers;
        };
        long amount = (long) supply.count() * (supply.stacks() ? stackSize : 1) * multiplier;
        if (amount > Integer.MAX_VALUE) throw new IllegalArgumentException("Supply cost is too large for " + supply.item() + ".");
        return (int) amount;
    }

    static ItemStack plainItem(String id) {
        var item = Registries.ITEM.get(Identifier.of(id));
        if (item == Items.AIR) throw new IllegalArgumentException("Unknown cost item: " + id);
        return new ItemStack(item);
    }

    static int cell(AreaBounds bounds, BlockPos pos) {
        return offsetCell(bounds, new BlockPosition(pos.getX() - bounds.min().x(), pos.getY() - bounds.min().y(),
                pos.getZ() - bounds.min().z()));
    }

    static int offsetCell(AreaBounds bounds, BlockPosition offset) {
        int x = offset.x();
        int y = offset.y();
        int z = offset.z();
        if (x < 0 || x >= bounds.sizeX() || y < 0 || y >= bounds.sizeY() || z < 0 || z >= bounds.sizeZ()) {
            throw new IllegalArgumentException("Choose a fuel container inside the source vessel Region.");
        }
        return x + bounds.sizeX() * (z + bounds.sizeZ() * y);
    }

    static Quote quote(MinecraftServer server, VesselInspection.Result evidence, Map<String, Integer> costs, List<Integer> stores) {
        var quote = preview(server, evidence, costs, stores);
        String shortage = quote.shortage(stores.size());
        if (shortage != null) throw new IllegalStateException(shortage);
        return quote;
    }

    static Quote preview(MinecraftServer server, VesselInspection.Result evidence, Map<String, Integer> costs, List<Integer> stores) {
        if (costs.isEmpty()) return new Quote(evidence, List.of());
        if (stores.isEmpty()) throw new IllegalArgumentException("Specify a single chest or barrel on the vessel for the route cost.");
        AreaSnapshot arrival = evidence.landingAfter();
        var copies = stores.stream().map(index -> store(server, arrival, evidence.source().bounds(), index)).toList();
        var totals = new ArrayList<Total>();
        for (var cost : costs.entrySet()) {
            ItemStack plain = plainItem(cost.getKey());
            int needed = cost.getValue();
            int aboard = 0;
            for (var copy : copies) {
                var inventory = copy.inventory();
                for (int slot = 0; slot < inventory.size(); slot++) {
                    ItemStack stack = inventory.getStack(slot);
                    if (!ItemStack.areItemsAndComponentsEqual(plain, stack)) continue;
                    aboard += stack.getCount();
                    int take = Math.min(needed, stack.getCount());
                    if (take == 0) continue;
                    inventory.setStack(slot, take == stack.getCount() ? ItemStack.EMPTY : stack.copyWithCount(stack.getCount() - take));
                    needed -= take;
                }
            }
            totals.add(new Total(cost.getKey(), aboard, cost.getValue()));
        }
        if (totals.stream().anyMatch(total -> total.remaining() < 0)) return new Quote(evidence, totals);
        var entities = new LinkedHashMap<>(arrival.blockEntities());
        for (var copy : copies) {
            entities.put(copy.cell(), copy.entity().createNbtWithIdentifyingData(server.getRegistryManager()).toString());
        }
        var charged = new AreaSnapshot(arrival.bounds(), arrival.palette(), arrival.paletteIndices(), entities);
        return new Quote(new VesselInspection.Result(evidence.source(), evidence.landingBefore(), charged,
                evidence.blocks(), evidence.blockEntities()), totals);
    }

    private static Store store(MinecraftServer server, AreaSnapshot arrival, AreaBounds source, int index) {
        var cell = arrival.cell(index);
        var state = VesselTransfer.decode(server, cell);
        boolean chest = state.isOf(Blocks.CHEST) && state.get(ChestBlock.CHEST_TYPE) == ChestType.SINGLE;
        if ((!chest && !state.isOf(Blocks.BARREL)) || cell.blockEntityNbt() == null) {
            throw new IllegalArgumentException("The supply store at " + VesselTransfer.position(source, index).toShortString()
                    + " must be a single chest or a barrel.");
        }
        BlockEntity copy;
        try {
            copy = BlockEntity.createFromNbt(VesselTransfer.position(arrival.bounds(), index), state,
                    StringNbtReader.readCompound(cell.blockEntityNbt()), server.getRegistryManager());
        } catch (CommandSyntaxException invalid) {
            throw new IllegalArgumentException("Fuel container data is invalid.", invalid);
        }
        if (!(copy instanceof Inventory inventory)) throw new IllegalArgumentException("Fuel container inventory could not be opened.");
        return new Store(index, copy, inventory);
    }

    record Total(String item, int aboard, int cost) {
        int remaining() { return aboard - cost; }
    }
    record Quote(VesselInspection.Result evidence, List<Total> totals) {
        Quote { totals = List.copyOf(totals); }

        String shortage(int storeCount) {
            for (var total : totals) {
                if (total.remaining() < 0) {
                    return (storeCount == 1 ? "The fuel container is short " : "The supply stores are short ")
                            + -total.remaining() + " " + total.item() + ".";
                }
            }
            return null;
        }
    }
    private record Store(int cell, BlockEntity entity, Inventory inventory) {}
}
