package io.github.lijiahua1024.rotcennoc.testmod;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

public class TestExplodeBlock extends Block {
    public TestExplodeBlock(Properties properties) {
        super(properties);
    }

    @Override
    public boolean canDropFromExplosion(BlockState state, BlockGetter level, BlockPos pos, Explosion explosion) {
        boolean result = TestHooks.canDropFromExplosion(pos);
        TestHooks.emit("IForgeBlock.canDropFromExplosion",
                "pos", pos.toShortString(),
                "result", result);
        return result;
    }

    @Override
    public void onBlockExploded(BlockState state, Level level, BlockPos pos, Explosion explosion) {
        Vec3 expPos = explosion.getPosition();
        Entity exploder = explosion.getExploder();
        TestHooks.emit("IForgeBlock.onBlockExploded",
                "pos", pos.toShortString(),
                "expX", expPos.x + "d",
                "expY", expPos.y + "d",
                "expZ", expPos.z + "d",
                "exploder", exploder == null ? "null" : BuiltInRegistries.ENTITY_TYPE.getKey(exploder.getType()).toString());
        super.onBlockExploded(state, level, pos, explosion);
    }

    @Override
    public void wasExploded(Level level, BlockPos pos, Explosion explosion) {
        TestHooks.emit("Block.wasExploded", "pos", pos.toShortString());
        super.wasExploded(level, pos, explosion);
    }
}
