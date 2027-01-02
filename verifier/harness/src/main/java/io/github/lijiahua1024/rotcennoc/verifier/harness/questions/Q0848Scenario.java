package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.decoration.Painting;
import net.minecraft.world.entity.decoration.PaintingVariant;
import net.minecraft.world.entity.decoration.PaintingVariants;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q0848: {@code net/minecraft/world/entity/decoration/HangingEntity#m_7088_} (survives).
 *
 * <p>Covers {@code HangingEntity.java.patch#1.1}:
 * {@code if (Block.canSupportCenter(this.level(), blockpos$mutableblockpos, this.direction)) continue;}.
 */
public final class Q0848Scenario implements QuestionScenario {
    private static final ResourceLocation NON_SOLID_SUPPORT_ID =
            new ResourceLocation(TestMod.MOD_ID, "q0848_non_solid_support_block");
    private static final BlockPos PAINTING_POS = QuestionArena.ORIGIN.above();
    private static final BlockPos SUPPORT_POS = PAINTING_POS.north();

    @Override
    public String questionId() {
        return "Q0848";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Block nonSolidSupport = getOrRegisterNonSolidSupportBlock();
        Holder<PaintingVariant> kebab = BuiltInRegistries.PAINTING_VARIANT.getHolderOrThrow(PaintingVariants.KEBAB);
        Painting painting = new Painting(level, PAINTING_POS, Direction.SOUTH, kebab);

        try {
            level.setBlock(PAINTING_POS, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);

            // Case 1: Block with canSupportCenter == true and isSolid == false.
            // Forge returns true; reverted vanilla returns false.
            probe(ctx, level, painting, "non_solid_support_center", nonSolidSupport.defaultBlockState());

            // Case 2: Standard solid stone block -> both return true.
            probe(ctx, level, painting, "solid_stone", Blocks.STONE.defaultBlockState());

            // Case 3: Air -> both return false.
            probe(ctx, level, painting, "air", Blocks.AIR.defaultBlockState());
        } finally {
            level.setBlock(SUPPORT_POS, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            painting.discard();
        }
    }

    private static void probe(ScenarioContext ctx, ServerLevel level, Painting painting,
                              String caseName, BlockState supportState) {
        level.setBlock(SUPPORT_POS, supportState, Block.UPDATE_CLIENTS);
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("canSupportCenter", Block.canSupportCenter(level, SUPPORT_POS, Direction.SOUTH));
        out.addProperty("isSolid", supportState.isSolid());
        out.addProperty("survives", painting.survives());
        ctx.recordReturn("HangingEntity.survives", out);
    }

    @SuppressWarnings("unchecked")
    private static Block getOrRegisterNonSolidSupportBlock() {
        Block existing = ForgeRegistries.BLOCKS.getValue(NON_SOLID_SUPPORT_ID);
        if (ForgeRegistries.BLOCKS.containsKey(NON_SOLID_SUPPORT_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Block> blockReg = (ForgeRegistry<Block>) ForgeRegistries.BLOCKS;
        MappedRegistry<?> builtinBlocks = (MappedRegistry<?>) (Object) BuiltInRegistries.BLOCK;
        builtinBlocks.unfreeze();
        blockReg.unfreeze();
        try {
            Block block = new Block(BlockBehaviour.Properties.copy(Blocks.STONE).forceSolidOff());
            blockReg.register(NON_SOLID_SUPPORT_ID, block);
            return block;
        } finally {
            blockReg.freeze();
            builtinBlocks.freeze();
        }
    }
}
