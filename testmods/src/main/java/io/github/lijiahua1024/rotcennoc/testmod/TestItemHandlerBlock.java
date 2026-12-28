package io.github.lijiahua1024.rotcennoc.testmod;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;

/**
 * Non-Container EntityBlock exposing Forge ForgeCapabilities.ITEM_HANDLER for Hopper extract tests.
 */
public class TestItemHandlerBlock extends Block implements EntityBlock {
    public TestItemHandlerBlock(Properties properties) {
        super(properties);
    }

    @Override
    public @Nullable BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new TestItemHandlerBlockEntity(pos, state);
    }
}
