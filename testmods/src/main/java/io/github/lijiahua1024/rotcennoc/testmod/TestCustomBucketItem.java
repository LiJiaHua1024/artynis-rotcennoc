package io.github.lijiahua1024.rotcennoc.testmod;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BucketItem;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.material.Fluid;
import org.jetbrains.annotations.Nullable;

import java.util.function.Supplier;

/**
 * Custom Forge supplier-backed BucketItem exposing protected playEmptySound (m_7718_)
 * for Task 11 Group 4 (BucketItem#m_7718_).
 */
public class TestCustomBucketItem extends BucketItem {
    public TestCustomBucketItem(Supplier<? extends Fluid> fluidSupplier, Properties properties) {
        super(fluidSupplier, properties);
    }

    public void triggerPlayEmptySound(@Nullable Player player, LevelAccessor level, BlockPos pos) {
        this.playEmptySound(player, level, pos);
    }
}
