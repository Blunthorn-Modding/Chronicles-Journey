package io.github.chronicle.journey;

import com.mojang.serialization.JsonOps;
import io.github.chronicle.core.areas.AreaSnapshot;
import io.github.chronicle.core.loot.LootRoller;
import io.github.chronicle.core.loot.LootEntry;
import io.github.chronicle.core.loot.LootType;
import io.github.chronicle.core.server.ChestAuthoring;
import io.github.chronicle.core.server.TypedChestLoot;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Random;
import java.util.random.RandomGenerator;
import net.minecraft.block.Blocks;
import net.minecraft.block.ChestBlock;
import net.minecraft.block.enums.ChestType;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtList;
import net.minecraft.nbt.NbtOps;
import net.minecraft.registry.RegistryOps;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.math.BlockPos;

/** Resolves Core's source binding into the inventory of this raid's temporary copy. */
final class PirateLoot {
    private PirateLoot() {}

    static AreaSnapshot prepare(MinecraftServer server, AreaSnapshot snapshot, RandomGenerator random) {
        var bounds = snapshot.bounds();
        var bindings = ChestAuthoring.service(server).state().bindings().values().stream()
                .filter(binding -> binding.typed() && binding.directTarget().dimension().equals(bounds.dimension()))
                .filter(binding -> {
                    var target = binding.directTarget();
                    return StormDebris.contains(bounds, new BlockPos(target.x(), target.y(), target.z()));
                }).sorted(java.util.Comparator.comparing(io.github.chronicle.core.content.ChestBinding::id)).toList();
        if (bindings.isEmpty()) return snapshot;
        var entities = new LinkedHashMap<>(snapshot.blockEntities());
        var tables = TypedChestLoot.types(server);
        for (var binding : bindings) {
            var target = binding.directTarget();
            int index = VesselSupplies.cell(bounds, new BlockPos(target.x(), target.y(), target.z()));
            var cell = snapshot.cell(index);
            var state = VesselTransfer.decode(server, cell);
            String id = net.minecraft.registry.Registries.BLOCK.getId(state.getBlock()).toString();
            boolean single = state.isOf(Blocks.BARREL) || ((state.isOf(Blocks.CHEST) || state.isOf(Blocks.TRAPPED_CHEST))
                    && state.get(ChestBlock.CHEST_TYPE) == ChestType.SINGLE);
            if (!single || !id.equals(target.expectedBlock()) || cell.blockEntityNbt() == null) {
                throw new IllegalStateException("Pirate loot binding " + binding.id()
                        + " needs a matching single chest or barrel in the Region's saved Start state.");
            }
            var table = tables.get(binding.lootType());
            if (table == null) throw new IllegalStateException("Pirate loot table is unavailable: " + binding.lootType() + ".");
            if (binding.directBook() != null || !table.books().isEmpty()) {
                throw new IllegalStateException("Pirate loot table " + table.label() + " needs ordinary items. Use a permanent chest for Books & Lore deliveries.");
            }
            var nbt = VesselInspection.readBlockEntity(cell, new BlockPos(target.x(), target.y(), target.z()));
            nbt.put("Items", roll(server, table, new Random(random.nextLong())));
            entities.put(index, nbt.toString());
        }
        return new AreaSnapshot(bounds, snapshot.palette(), snapshot.paletteIndices(), entities);
    }

    private static NbtList roll(MinecraftServer server, LootType table, Random random) {
        var nbtOps = RegistryOps.of(NbtOps.INSTANCE, server.getRegistryManager());
        var rewards = new ArrayList<ItemStack>();
        for (var selected : LootRoller.roll(table, random)) {
            var template = templateStack(server, selected.entry());
            for (int remaining = selected.count(); remaining > 0;) {
                int count = Math.min(remaining, template.getMaxCount());
                if (rewards.size() == 27) throw new IllegalStateException("Pirate loot table " + table.label() + " exceeds 27 slots.");
                rewards.add(template.copyWithCount(count));
                remaining -= count;
            }
        }
        List<Integer> slots = new ArrayList<>();
        for (int i = 0; i < 27; i++) slots.add(i);
        Collections.shuffle(slots, random);
        var items = new NbtList();
        for (int i = 0; i < rewards.size(); i++) {
            var encoded = (NbtCompound) ItemStack.CODEC.encodeStart(nbtOps, rewards.get(i)).getOrThrow();
            if (encoded.toString().contains("chronicle_book")) {
                throw new IllegalStateException("Pirate loot cannot copy a managed Books & Lore item.");
            }
            encoded.putByte("Slot", slots.get(i).byteValue());
            items.add(encoded);
        }
        return items;
    }

    static void validateTable(MinecraftServer server, LootType table) {
        var nbtOps = RegistryOps.of(NbtOps.INSTANCE, server.getRegistryManager());
        for (var entry : table.entries()) {
            var stack = templateStack(server,entry);
            if (stack.isEmpty() || ItemStack.CODEC.encodeStart(nbtOps, stack).getOrThrow().toString().contains("chronicle_book")) {
                throw new IllegalArgumentException("Pirate loot table " + table.label() + " needs ordinary items.");
            }
        }
    }

    private static ItemStack templateStack(MinecraftServer server, LootEntry entry) {
        var jsonOps = RegistryOps.of(JsonOps.INSTANCE, server.getRegistryManager());
        var json = new com.google.gson.JsonObject();
        json.addProperty("id", entry.item());
        json.addProperty("count", 1);
        var components = com.google.gson.JsonParser.parseString(entry.componentsJson()).getAsJsonObject();
        if (!components.isEmpty()) json.add("components", components);
        return ItemStack.CODEC.parse(jsonOps, json).getOrThrow();
    }
}
