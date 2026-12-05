package io.github.chronicle.journey;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import io.github.chronicle.core.areas.AreaBounds;
import io.github.chronicle.core.areas.AreaSnapshot;
import java.util.LinkedHashMap;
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

/** Calculates the arrival inventory by debiting a detached copy of one explicitly selected store. */
final class VesselSupplies {
    private VesselSupplies() {}

    static int cell(AreaBounds bounds, BlockPos pos) {
        int x = pos.getX() - bounds.min().x();
        int y = pos.getY() - bounds.min().y();
        int z = pos.getZ() - bounds.min().z();
        if (x < 0 || x >= bounds.sizeX() || y < 0 || y >= bounds.sizeY() || z < 0 || z >= bounds.sizeZ()) {
            throw new IllegalArgumentException("Choose a fuel container inside the source vessel Region.");
        }
        return x + bounds.sizeX() * (z + bounds.sizeZ() * y);
    }

    static VesselInspection.Result debitArrival(MinecraftServer server, VesselInspection.Result evidence,
                                               Map<String, Integer> costs, int fuelCell) {
        if (costs.isEmpty()) return evidence;
        if (fuelCell < 0) throw new IllegalArgumentException("Specify a single chest or barrel on the vessel for the route cost.");
        AreaSnapshot arrival = evidence.landingAfter();
        var cell = arrival.cell(fuelCell);
        var state = VesselTransfer.decode(server, cell);
        boolean chest = state.isOf(Blocks.CHEST) && state.get(ChestBlock.CHEST_TYPE) == ChestType.SINGLE;
        if ((!chest && !state.isOf(Blocks.BARREL)) || cell.blockEntityNbt() == null) {
            throw new IllegalArgumentException("The selected fuel container must be a single chest or a barrel.");
        }
        BlockEntity copy;
        try {
            copy = BlockEntity.createFromNbt(VesselTransfer.position(arrival.bounds(), fuelCell), state,
                    StringNbtReader.readCompound(cell.blockEntityNbt()), server.getRegistryManager());
        } catch (CommandSyntaxException invalid) {
            throw new IllegalArgumentException("Fuel container data is invalid.", invalid);
        }
        if (!(copy instanceof Inventory inventory)) throw new IllegalArgumentException("Fuel container inventory could not be opened.");
        for (var cost : costs.entrySet()) {
            var item = Registries.ITEM.get(Identifier.of(cost.getKey()));
            if (item == Items.AIR) throw new IllegalArgumentException("Unknown cost item: " + cost.getKey());
            ItemStack plain = new ItemStack(item);
            int needed = cost.getValue();
            for (int slot = 0; slot < inventory.size() && needed > 0; slot++) {
                ItemStack stack = inventory.getStack(slot);
                if (!ItemStack.areItemsAndComponentsEqual(plain, stack)) continue;
                int take = Math.min(needed, stack.getCount());
                inventory.setStack(slot, take == stack.getCount() ? ItemStack.EMPTY : stack.copyWithCount(stack.getCount() - take));
                needed -= take;
            }
            if (needed > 0) throw new IllegalStateException("The fuel container is short " + needed + " " + cost.getKey() + ".");
        }
        var entities = new LinkedHashMap<>(arrival.blockEntities());
        entities.put(fuelCell, copy.createNbtWithIdentifyingData(server.getRegistryManager()).toString());
        var charged = new AreaSnapshot(arrival.bounds(), arrival.palette(), arrival.paletteIndices(), entities);
        return new VesselInspection.Result(evidence.source(), evidence.landingBefore(), charged, evidence.blocks(), evidence.blockEntities());
    }
}
