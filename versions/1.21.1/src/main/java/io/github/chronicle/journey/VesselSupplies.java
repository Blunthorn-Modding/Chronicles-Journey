package io.github.chronicle.journey;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import io.github.chronicle.core.areas.AreaBounds;
import io.github.chronicle.core.areas.AreaSnapshot;
import io.github.chronicle.core.authoring.BlockPosition;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.fabricmc.fabric.api.tag.convention.v2.ConventionalItemTags;
import net.minecraft.block.Blocks;
import net.minecraft.block.ChestBlock;
import net.minecraft.block.enums.ChestType;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.component.DataComponentTypes;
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
    // Amounts in the food pool use tenths of a saturation point. A plain bread is one configured ration.
    private static final int SATURATION_SCALE = 10;
    private static final int RATION = 60;
    private static final int RATIONS_PER_STACK = 64;

    private VesselSupplies() {}

    static Map<String, Integer> costs(JourneyConfig.Route route, PassengerManifest manifest) {
        var costs = new LinkedHashMap<String, Integer>();
        for (var supply : route.supplies()) {
            if (manifest == null && (supply.basis() == JourneyConfig.Basis.TRAVELER
                    || supply.basis() == JourneyConfig.Basis.DISTANCE_TRAVELER)) {
                throw new IllegalStateException("Use passenger passage for a per-traveler supply cost.");
            }
            int travelers = manifest == null ? 0 : manifest.travelers().size();
            costs.put(supply.item(), pricedAmount(supply, route.distance(), travelers));
        }
        return costs;
    }

    static int pricedAmount(JourneyConfig.Cost supply, int distance, int travelers) {
        if (!isFoodPool(supply.item())) {
            return amount(supply, plainItem(supply.item()).getMaxCount(), distance, travelers);
        }
        int rations = amount(supply, RATIONS_PER_STACK, distance, travelers);
        if (rations > Integer.MAX_VALUE / RATION) throw new IllegalArgumentException("Food cost is too large.");
        return rations * RATION;
    }

    static boolean isFoodPool(String item) {
        return JourneyConfig.FOOD_POOL.equals(item);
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
        var copies = new ArrayList<Store>();
        for (int index : stores) {
            var copy = store(server, arrival, index);
            if (copy != null) copies.add(copy);
        }
        if (copies.isEmpty()) throw new IllegalStateException("No marked supply chest or barrel remains. Replace one before departing.");
        var totals = new ArrayList<Total>();
        // A food item already reserved as an exact cost cannot be spent again on rations.
        for (var cost : costs.entrySet()) {
            if (!isFoodPool(cost.getKey())) totals.add(debit(copies, cost.getKey(), cost.getValue()));
        }
        Integer food = costs.get(JourneyConfig.FOOD_POOL);
        if (food != null) totals.add(debit(copies, JourneyConfig.FOOD_POOL, food));
        if (totals.stream().anyMatch(total -> total.remaining() < 0)) return new Quote(evidence, totals);
        var entities = new LinkedHashMap<>(arrival.blockEntities());
        for (var copy : copies) {
            entities.put(copy.cell(), copy.entity().createNbtWithIdentifyingData(server.getRegistryManager()).toString());
        }
        var charged = new AreaSnapshot(arrival.bounds(), arrival.palette(), arrival.paletteIndices(), entities);
        return new Quote(new VesselInspection.Result(evidence.source(), evidence.landingBefore(), charged,
                evidence.blocks(), evidence.blockEntities(), evidence.cargo()), totals);
    }

    private static Total debit(List<Store> stores, String item, int cost) {
        boolean food = isFoodPool(item);
        ItemStack exact = food ? ItemStack.EMPTY : plainItem(item);
        long aboard = 0;
        long spent = 0;
        var foodItems = new LinkedHashMap<String, Integer>();
        for (var store : stores) {
            var inventory = store.inventory();
            for (int slot = 0; slot < inventory.size(); slot++) {
                ItemStack stack = inventory.getStack(slot);
                if (stack.isEmpty()) continue;
                int value = food ? foodValue(stack) : ItemStack.areItemsAndComponentsEqual(exact, stack) ? 1 : 0;
                if (value == 0) continue;
                aboard += (long) value * stack.getCount();
                int take = takeCount(cost - spent, value, stack.getCount());
                if (take == 0) continue;
                inventory.setStack(slot, take == stack.getCount() ? ItemStack.EMPTY : stack.copyWithCount(stack.getCount() - take));
                spent += (long) value * take;
                if (food) foodItems.merge(Registries.ITEM.getId(stack.getItem()).toString(), take, Integer::sum);
            }
        }
        long remaining = spent < cost ? aboard - cost : aboard - spent;
        var debit = spent < cost ? List.<JourneyUi.Debit>of() : foodItems.entrySet().stream()
                .map(stack -> new JourneyUi.Debit(stack.getKey(), stack.getValue())).toList();
        return new Total(item, aboard, cost, remaining, debit);
    }

    static int takeCount(long needed, int value, int available) {
        if (needed <= 0) return 0;
        return (int) Math.min(available, (needed + value - 1) / value);
    }

    private static int foodValue(ItemStack stack) {
        var food = stack.get(DataComponentTypes.FOOD);
        if (food == null || (stack.getUseAction() != net.minecraft.util.UseAction.EAT && stack.getUseAction() != net.minecraft.util.UseAction.DRINK) || !stack.isIn(ConventionalItemTags.FOODS)
                || !ItemStack.areItemsAndComponentsEqual(new ItemStack(stack.getItem()), stack)) return 0;
        return saturationUnits(food.saturation());
    }

    static int saturationUnits(float saturation) {
        return Float.isFinite(saturation) && saturation > 0 ? Math.round(saturation * SATURATION_SCALE) : 0;
    }

    static String formatAmount(String item, long units) {
        if (!isFoodPool(item)) return Long.toString(units);
        long tenths = units % SATURATION_SCALE;
        return units / SATURATION_SCALE + (tenths == 0 ? "" : "." + tenths);
    }

    static String costLabel(String item, long amount) {
        return isFoodPool(item) ? formatAmount(item, amount) + " food saturation points" : amount + " " + item;
    }

    private static Store store(MinecraftServer server, AreaSnapshot arrival, int index) {
        var cell = arrival.cell(index);
        var state = VesselTransfer.decode(server, cell);
        boolean chest = state.isOf(Blocks.CHEST) && state.get(ChestBlock.CHEST_TYPE) == ChestType.SINGLE;
        if (!chest && !state.isOf(Blocks.BARREL)) return null;
        if (cell.blockEntityNbt() == null) throw new IllegalArgumentException("A supply container is missing its inventory data.");
        BlockEntity copy;
        try {
            copy = BlockEntity.createFromNbt(VesselTransfer.position(arrival.bounds(), index), state,
                    StringNbtReader.parse(cell.blockEntityNbt()), server.getRegistryManager());
        } catch (CommandSyntaxException invalid) {
            throw new IllegalArgumentException("Fuel container data is invalid.", invalid);
        }
        if (!(copy instanceof Inventory inventory)) throw new IllegalArgumentException("Fuel container inventory could not be opened.");
        return new Store(index, copy, inventory);
    }

    record Total(String item, long aboard, long cost, long remaining, List<JourneyUi.Debit> food) {}
    record Quote(VesselInspection.Result evidence, List<Total> totals) {
        Quote { totals = List.copyOf(totals); }

        String shortage(int storeCount) {
            for (var total : totals) {
                if (total.remaining() < 0) {
                    return (storeCount == 1 ? "The fuel container is short " : "The supply stores are short ")
                            + costLabel(total.item(), -total.remaining()) + ".";
                }
            }
            return null;
        }
    }
    private record Store(int cell, BlockEntity entity, Inventory inventory) {}
}
