package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.EnchantmentTableBlock;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q1229: {@code net/minecraft/world/level/block/EnchantmentTableBlock#m_207909_}
 * (isValidBookShelf).
 *
 * <p>Covers {@code EnchantmentTableBlock.java.patch#1.1}: checking
 * {@code state.getEnchantPowerBonus(level, pos) != 0} instead of
 * {@code BlockTags.ENCHANTMENT_POWER_PROVIDER}.
 */
public final class Q1229Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_SHELF_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1229_enchant_power_block");
    private static final BlockPos TABLE_POS = QuestionArena.ORIGIN;
    private static final BlockPos OFFSET = new BlockPos(2, 0, 0);
    private static final BlockPos SHELF_POS = TABLE_POS.offset(OFFSET);
    private static final BlockPos GAP_POS = TABLE_POS.offset(1, 0, 0);

    @Override
    public String questionId() {
        return "Q1229";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Block customShelf = getOrRegisterCustomShelf();
        try {
            runCase(ctx, level, customShelf.defaultBlockState(), Blocks.AIR.defaultBlockState(), "custom_power_clear_gap");
            runCase(ctx, level, customShelf.defaultBlockState(), Blocks.STONE.defaultBlockState(), "custom_power_blocked_gap");
            runCase(ctx, level, Blocks.BOOKSHELF.defaultBlockState(), Blocks.AIR.defaultBlockState(), "vanilla_bookshelf");
            runCase(ctx, level, Blocks.STONE.defaultBlockState(), Blocks.AIR.defaultBlockState(), "plain_stone");
        } finally {
            level.setBlock(SHELF_POS, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            level.setBlock(GAP_POS, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
        }
    }

    private static void runCase(ScenarioContext ctx, ServerLevel level, BlockState shelf,
                                BlockState gap, String caseName) {
        level.setBlock(SHELF_POS, shelf, Block.UPDATE_CLIENTS);
        level.setBlock(GAP_POS, gap, Block.UPDATE_CLIENTS);
        boolean valid = EnchantmentTableBlock.isValidBookShelf(level, TABLE_POS, OFFSET);
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("valid", valid);
        ctx.recordReturn("EnchantmentTableBlock.isValidBookShelf", out);
    }

    @SuppressWarnings("unchecked")
    private static Block getOrRegisterCustomShelf() {
        Block existing = ForgeRegistries.BLOCKS.getValue(CUSTOM_SHELF_ID);
        if (ForgeRegistries.BLOCKS.containsKey(CUSTOM_SHELF_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Block> blockReg = (ForgeRegistry<Block>) ForgeRegistries.BLOCKS;
        MappedRegistry<?> builtinBlocks = (MappedRegistry<?>) (Object) BuiltInRegistries.BLOCK;
        builtinBlocks.unfreeze();
        blockReg.unfreeze();
        try {
            Block b = new Block(BlockBehaviour.Properties.copy(Blocks.STONE)) {
                @Override
                public float getEnchantPowerBonus(BlockState state, LevelReader level, BlockPos pos) {
                    return 2.0F;
                }
            };
            blockReg.register(CUSTOM_SHELF_ID, b);
            return b;
        } finally {
            blockReg.freeze();
            builtinBlocks.freeze();
        }
    }
}
