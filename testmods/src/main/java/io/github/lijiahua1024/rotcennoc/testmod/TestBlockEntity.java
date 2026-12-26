package io.github.lijiahua1024.rotcennoc.testmod;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

public class TestBlockEntity extends BlockEntity {
    private int vanillaVal;

    public TestBlockEntity(BlockPos pos, BlockState state) {
        super(TestMod.TEST_BLOCK_ENTITY.get(), pos, state);
    }

    public int getVanillaVal() {
        return vanillaVal;
    }

    public void setVanillaVal(int vanillaVal) {
        this.vanillaVal = vanillaVal;
        setChanged();
    }

    @Override
    protected void saveAdditional(CompoundTag tag) {
        super.saveAdditional(tag);
        tag.putInt("vanilla_val", vanillaVal);
    }

    @Override
    public void load(CompoundTag tag) {
        super.load(tag);
        this.vanillaVal = tag.getInt("vanilla_val");
    }
}
