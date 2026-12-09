package io.github.chronicle.journey;

import io.github.chronicle.core.areas.AreaCell;
import io.github.chronicle.core.books.BookKeepRequest;
import io.github.chronicle.core.server.BookDeliveryRuntime;
import io.github.chronicle.core.server.ChestAuthoring;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.ChestBlock;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.block.entity.LecternBlockEntity;
import net.minecraft.block.enums.ChestType;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.inventory.Inventory;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtElement;
import net.minecraft.nbt.NbtList;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.math.BlockPos;

/** Proves that managed Core books in supported live storage keep their full stacks and slots. */
final class VesselLore {
    private static final String MARKER = "chronicle_book";

    private VesselLore() {}

    static boolean mayContainMarker(AreaCell cell) {
        return cell.blockEntityNbt() != null && cell.blockEntityNbt().contains(MARKER);
    }

    static void requireSameBooks(MinecraftServer server, BlockState state, AreaCell origin, BlockPos originPos,
                                 AreaCell arrival, BlockPos arrivalPos) {
        var source = books(server, state, originPos, VesselInspection.readBlockEntity(origin, originPos));
        var landing = books(server, state, arrivalPos, VesselInspection.readBlockEntity(arrival, arrivalPos));
        if (!source.keySet().equals(landing.keySet()) || source.entrySet().stream()
                .anyMatch(entry -> !ItemStack.areEqual(entry.getValue(), landing.get(entry.getKey())))) {
            throw at(originPos, "Transfer would change or consume a managed Chronicle book");
        }
    }

    static Map<Integer, ItemStack> books(MinecraftServer server, BlockState state, BlockPos pos, NbtCompound data) {
        int markers = countMarkers(data);
        if (markers == 0) return Map.of();
        var entity = BlockEntity.createFromNbt(pos, state, data.copy(), server.getRegistryManager());
        var books = new HashMap<Integer, ItemStack>();
        boolean singleChest = state.isOf(Blocks.CHEST) && state.get(ChestBlock.CHEST_TYPE) == ChestType.SINGLE;
        if ((singleChest || state.isOf(Blocks.BARREL)) && entity instanceof Inventory inventory) {
            for (int slot = 0; slot < inventory.size(); slot++) {
                addBook(server, pos, slot, inventory.getStack(slot), books);
            }
        } else if (state.isOf(Blocks.LECTERN) && entity instanceof LecternBlockEntity lectern) {
            addBook(server, pos, 0, lectern.getBook(), books);
        } else {
            throw at(pos, "Move managed Chronicle books into a single chest, barrel or lectern aboard the ship");
        }
        if (markers != books.size()) {
            throw at(pos, "Take nested managed Chronicle books out of packed items before departure");
        }
        return books;
    }

    private static void addBook(MinecraftServer server, BlockPos pos, int slot, ItemStack stack,
                                Map<Integer, ItemStack> books) {
        var customData = stack.get(DataComponentTypes.CUSTOM_DATA);
        if (customData == null || !customData.copyNbt().contains(MARKER)) return;
        var ledger = ChestAuthoring.service(server).state().bookDelivery();
        String id = BookDeliveryRuntime.authenticBook(server, stack);
        var delivery = id == null ? null : ledger.deliveries().get(id);
        if (delivery == null || !delivery.issued() || !delivery.pendingOperationIds().isEmpty()) {
            throw at(pos, "Chronicle book in slot " + slot + " has an unverified or unfinished Core delivery");
        }
        var keep = ledger.keepRequests().get(id);
        if (keep != null && keep.status() != BookKeepRequest.Status.CANCELLED
                && keep.status() != BookKeepRequest.Status.COMPLETED_FOUND) {
            throw at(pos, "Resolve 'Keep placed until found' for Chronicle book " + id + " before moving it");
        }
        books.put(slot, stack);
    }

    static int countMarkers(NbtCompound data) {
        if (data == null) return 0;
        var pending = new ArrayDeque<NbtElement>();
        pending.push(data);
        int count = 0;
        while (!pending.isEmpty()) {
            var value = pending.pop();
            if (value instanceof NbtCompound compound) {
                for (String key : compound.getKeys()) {
                    if (key.equals(MARKER)) count++;
                    pending.push(compound.get(key));
                }
            } else if (value instanceof NbtList list) {
                for (var entry : list) pending.push(entry);
            }
        }
        return count;
    }

    private static IllegalStateException at(BlockPos pos, String message) {
        return new IllegalStateException(message + " at " + pos.toShortString() + ".");
    }
}
