package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.NbtJson;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q0688: {@code net/minecraft/world/entity/Entity#m_216986_} (getOnPos(float)).
 *
 * <p>Covers {@code Entity.java.patch#10.1}: checking
 * {@code state.collisionExtendsVertically(level, pos, this)} instead of hardcoded fence/wall/gate tags.
 */
public final class Q0688Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_EXT_BLOCK_ID =
            new ResourceLocation(TestMod.MOD_ID, "q0688_extending_collision_block");
    private static final BlockPos SUPPORT_POS = QuestionArena.ORIGIN;

    @Override
    public String questionId() {
        return "Q0688";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Block customExt = getOrRegisterCustomExtBlock();
        ExposedPig pig = new ExposedPig(level);
        pig.setNoAi(true);
        pig.setNoGravity(true);

        try {
            // Key discriminator: non-fence/non-wall block returning collisionExtendsVertically() == true.
            // Pig sits at y=101.5 above SUPPORT_POS (y=100); with yOffset=0.2, Forge keeps y=100, vanilla returns y=101.
            probe(ctx, level, pig, "custom_ext_y02", customExt.defaultBlockState(), 0.2F);
            probe(ctx, level, pig, "custom_ext_y06", customExt.defaultBlockState(), 0.6F);
            probe(ctx, level, pig, "stone_y02", Blocks.STONE.defaultBlockState(), 0.2F);
            probe(ctx, level, pig, "fence_y02", Blocks.OAK_FENCE.defaultBlockState(), 0.2F);
        } finally {
            level.setBlock(SUPPORT_POS, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            pig.discard();
        }
    }

    private static void probe(ScenarioContext ctx, ServerLevel level, ExposedPig pig,
                              String caseName, BlockState blockBelow, float yOffset) {
        level.setBlock(SUPPORT_POS, blockBelow, Block.UPDATE_CLIENTS);
        pig.setPos(SUPPORT_POS.getX() + 0.5D, SUPPORT_POS.getY() + 1.55D, SUPPORT_POS.getZ() + 0.5D);
        // Move down onto the block so Entity#mainSupportingBlockPos points at SUPPORT_POS.
        pig.move(MoverType.SELF, new Vec3(0.0D, -0.6D, 0.0D));

        BlockPos onPos = pig.probeGetOnPos(yOffset);
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("yOffset", NbtJson.f(yOffset));
        out.add("onPos", NbtJson.pos(onPos));
        ctx.recordReturn("Entity.getOnPos", out);
    }

    @SuppressWarnings("unchecked")
    private static Block getOrRegisterCustomExtBlock() {
        Block existing = ForgeRegistries.BLOCKS.getValue(CUSTOM_EXT_BLOCK_ID);
        if (ForgeRegistries.BLOCKS.containsKey(CUSTOM_EXT_BLOCK_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Block> blockReg = (ForgeRegistry<Block>) ForgeRegistries.BLOCKS;
        MappedRegistry<?> builtinBlocks = (MappedRegistry<?>) (Object) BuiltInRegistries.BLOCK;
        builtinBlocks.unfreeze();
        blockReg.unfreeze();
        try {
            Block block = new Block(BlockBehaviour.Properties.copy(Blocks.STONE)) {
                @Override
                public VoxelShape getCollisionShape(BlockState state, BlockGetter level,
                                                    BlockPos pos, CollisionContext context) {
                    return Block.box(0.0D, 0.0D, 0.0D, 16.0D, 24.0D, 16.0D);
                }

                @Override
                public boolean collisionExtendsVertically(BlockState state, BlockGetter level,
                                                          BlockPos pos, Entity collidingEntity) {
                    return true;
                }
            };
            blockReg.register(CUSTOM_EXT_BLOCK_ID, block);
            return block;
        } finally {
            blockReg.freeze();
            builtinBlocks.freeze();
        }
    }

    private static final class ExposedPig extends Pig {
        ExposedPig(Level level) {
            super(EntityType.PIG, level);
        }

        BlockPos probeGetOnPos(float yOffset) {
            return this.getOnPos(yOffset);
        }
    }
}
