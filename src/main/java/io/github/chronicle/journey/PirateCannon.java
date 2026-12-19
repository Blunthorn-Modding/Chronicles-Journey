package io.github.chronicle.journey;

import com.mojang.serialization.MapCodec;
import io.github.chronicle.core.server.AreaChanges;
import net.fabricmc.fabric.api.itemgroup.v1.ItemGroupEvents;
import net.minecraft.block.AbstractBlock;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.HorizontalFacingBlock;
import net.minecraft.item.BlockItem;
import net.minecraft.item.Item;
import net.minecraft.item.ItemGroups;
import net.minecraft.item.ItemPlacementContext;
import net.minecraft.registry.Registries;
import net.minecraft.registry.Registry;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.state.StateManager;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.Direction;

/** Placeable fixture detected by the raid from the Core Region snapshot. */
final class PirateCannon extends HorizontalFacingBlock {
    private static final Identifier ID = Identifier.of("chronicle_journey", "cannon");
    private static final MapCodec<PirateCannon> CODEC = createCodec(PirateCannon::new);
    private static final PirateCannon BLOCK = Registry.register(Registries.BLOCK, ID,
            new PirateCannon(AbstractBlock.Settings.create().registryKey(RegistryKey.of(RegistryKeys.BLOCK, ID))
                    .strength(3.5F, 6).nonOpaque()));

    private PirateCannon(AbstractBlock.Settings settings) {
        super(settings);
        setDefaultState(getStateManager().getDefaultState().with(FACING, Direction.NORTH));
    }

    static void register() {
        var item = Registry.register(Registries.ITEM, ID, new BlockItem(BLOCK,
                new Item.Settings().registryKey(RegistryKey.of(RegistryKeys.ITEM, ID)).useBlockPrefixedTranslationKey()));
        ItemGroupEvents.modifyEntriesEvent(ItemGroups.FUNCTIONAL).register(entries -> entries.add(item));
        AreaChanges.registerBlockCaptureAdapter(ID.toString(), (server, world, pos, state, entity) -> new AreaChanges.CaptureData(null));
    }

    static boolean isCannon(BlockState state) { return state.isOf(BLOCK); }
    static Direction facing(BlockState state) { return state.get(FACING); }

    @Override protected MapCodec<? extends HorizontalFacingBlock> getCodec() { return CODEC; }
    @Override protected void appendProperties(StateManager.Builder<Block, BlockState> builder) { builder.add(FACING); }
    @Override public BlockState getPlacementState(ItemPlacementContext context) {
        return getDefaultState().with(FACING, context.getHorizontalPlayerFacing().getOpposite());
    }
}
