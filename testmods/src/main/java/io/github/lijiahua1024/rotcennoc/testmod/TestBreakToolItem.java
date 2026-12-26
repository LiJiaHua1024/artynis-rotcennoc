package io.github.lijiahua1024.rotcennoc.testmod;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

public class TestBreakToolItem extends Item {
    public TestBreakToolItem(Properties properties) {
        super(properties);
    }

    @Override
    public boolean onBlockStartBreak(ItemStack itemstack, BlockPos pos, Player player) {
        boolean cancel = TestHooks.onBlockStartBreakCancel;
        TestHooks.emit("IForgeItem.onBlockStartBreak",
                "pos", pos.toShortString(),
                "damage", itemstack.getDamageValue(),
                "cancel", cancel);
        return cancel;
    }

    @Override
    public boolean mineBlock(ItemStack stack, Level level, BlockState state, BlockPos pos, LivingEntity entity) {
        String worldBlockNow = BuiltInRegistries.BLOCK.getKey(level.getBlockState(pos).getBlock()).toString();
        int before = stack.getDamageValue();
        if (!level.isClientSide) {
            stack.hurtAndBreak(1, entity, e -> e.broadcastBreakEvent(EquipmentSlot.MAINHAND));
        }
        int after = stack.isEmpty() ? -1 : stack.getDamageValue();
        TestHooks.emit("Item.mineBlock",
                "pos", pos.toShortString(),
                "worldBlockDuringMine", worldBlockNow,
                "damageBefore", before,
                "damageAfter", after,
                "emptyAfter", stack.isEmpty());
        return true;
    }
}
