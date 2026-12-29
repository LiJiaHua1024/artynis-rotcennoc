package io.github.lijiahua1024.rotcennoc.testmod;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import org.jetbrains.annotations.Nullable;

public class TestBreakBlock extends Block {
    public TestBreakBlock(Properties properties) {
        super(properties);
    }

    @Override
    public void attack(BlockState state, Level level, BlockPos pos, Player player) {
        TestHooks.emit("Block.attack",
                "pos", pos.toShortString(),
                "player", player.getGameProfile().getName());
        super.attack(state, level, pos, player);
    }

    @Override
    public boolean canHarvestBlock(BlockState state, BlockGetter level, BlockPos pos, Player player) {
        Boolean override = TestHooks.canHarvestOverride;
        boolean result = override != null ? override : super.canHarvestBlock(state, level, pos, player);
        ItemStack held = player.getMainHandItem();
        TestHooks.emit("IForgeBlock.canHarvestBlock",
                "pos", pos.toShortString(),
                "tool", BuiltInRegistries.ITEM.getKey(held.getItem()).toString(),
                "toolDamage", held.getDamageValue(),
                "result", result);
        return result;
    }

    @Override
    public boolean onDestroyedByPlayer(BlockState state, Level level, BlockPos pos, Player player, boolean willHarvest, FluidState fluid) {
        ItemStack held = player.getMainHandItem();
        boolean result = !TestHooks.onDestroyedByPlayerReturnsFalse;
        TestHooks.emit("IForgeBlock.onDestroyedByPlayer",
                "pos", pos.toShortString(),
                "willHarvest", willHarvest,
                "toolEmpty", held.isEmpty(),
                "toolDamage", held.isEmpty() ? -1 : held.getDamageValue(),
                "willRemove", result);
        if (!result) {
            return false;
        }
        return super.onDestroyedByPlayer(state, level, pos, player, willHarvest, fluid);
    }

    @Override
    public void destroy(LevelAccessor level, BlockPos pos, BlockState state) {
        TestHooks.emit("Block.destroy",
                "pos", pos.toShortString(),
                "currentBlock", BuiltInRegistries.BLOCK.getKey(level.getBlockState(pos).getBlock()).toString());
        super.destroy(level, pos, state);
    }

    @Override
    public void playerDestroy(Level level, Player player, BlockPos pos, BlockState state, @Nullable BlockEntity blockEntity, ItemStack tool) {
        TestHooks.emit("Block.playerDestroy",
                "pos", pos.toShortString(),
                "tool", BuiltInRegistries.ITEM.getKey(tool.getItem()).toString(),
                "toolDamage", tool.getDamageValue());
        super.playerDestroy(level, player, pos, state, blockEntity, tool);
    }

    @Override
    public void popExperience(ServerLevel level, BlockPos pos, int amount) {
        TestHooks.emit("Block.popExperience",
                "pos", pos.toShortString(),
                "amount", amount);
        super.popExperience(level, pos, amount);
    }
}
