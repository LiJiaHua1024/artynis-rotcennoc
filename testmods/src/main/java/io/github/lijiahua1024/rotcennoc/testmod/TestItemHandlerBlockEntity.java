package io.github.lijiahua1024.rotcennoc.testmod;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.common.capabilities.Capability;
import net.minecraftforge.common.capabilities.ForgeCapabilities;
import net.minecraftforge.common.util.LazyOptional;
import net.minecraftforge.items.IItemHandler;
import net.minecraftforge.items.ItemStackHandler;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * BlockEntity holding a Forge ItemStackHandler without implementing vanilla Container.
 */
public class TestItemHandlerBlockEntity extends BlockEntity {
    private final ItemStackHandler handler = new ItemStackHandler(1);
    private LazyOptional<IItemHandler> handlerCap = LazyOptional.of(() -> handler);

    public TestItemHandlerBlockEntity(BlockPos pos, BlockState state) {
        super(TestMod.TEST_ITEM_HANDLER_BLOCK_ENTITY.get(), pos, state);
    }

    public ItemStackHandler getHandler() {
        return handler;
    }

    @Override
    public @NotNull <T> LazyOptional<T> getCapability(@NotNull Capability<T> cap, @Nullable Direction side) {
        if (cap == ForgeCapabilities.ITEM_HANDLER && (side == null || side == Direction.DOWN)) {
            return handlerCap.cast();
        }
        return super.getCapability(cap, side);
    }

    @Override
    public void invalidateCaps() {
        super.invalidateCaps();
        handlerCap.invalidate();
    }

    @Override
    public void reviveCaps() {
        super.reviveCaps();
        handlerCap = LazyOptional.of(() -> handler);
    }
}
